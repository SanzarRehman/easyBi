package com.easybi.share;

import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.share.ShareApi.Level;
import com.easybi.share.ShareRepository.Grant;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShareUnitTest {

    private static final AppUser USER = new AppUser(7, "u", "U", "", true, Set.of(Role.VIEWER));

    private final WorkspaceAccess workspaces = mock(WorkspaceAccess.class);
    private final ShareRepository shares = mock(ShareRepository.class);
    private final ItemAccess access = new ItemAccess(workspaces, shares);

    private void given(MemberRole workspaceRole, Grant grant) {
        when(workspaces.roleIn(any(), anyLong())).thenReturn(Optional.ofNullable(workspaceRole));
        when(shares.grant(7, ItemType.REPORT, 5, 9)).thenReturn(Optional.ofNullable(grant));
    }

    private Optional<MemberRole> role() {
        return access.roleOn(USER, ItemType.REPORT, 5, 9);
    }

    @Test
    void aShareRaisesTheWorkspaceRoleForOneItemOnly() {
        given(null, null);
        assertThat(role()).isEmpty();
        given(null, new Grant(Level.VIEW, false));
        assertThat(role()).contains(MemberRole.VIEWER);
        given(null, new Grant(Level.EDIT, false));
        assertThat(role()).as("EDIT for an outsider counts as VIEW").contains(MemberRole.VIEWER);
        given(MemberRole.VIEWER, new Grant(Level.EDIT, true));
        assertThat(role()).as("EDIT for a member: contributor on this item").contains(MemberRole.CONTRIBUTOR);
        given(MemberRole.CONTRIBUTOR, new Grant(Level.VIEW, true));
        assertThat(role()).as("a share never lowers a role").contains(MemberRole.CONTRIBUTOR);
        given(MemberRole.VIEWER, null);
        assertThat(role()).contains(MemberRole.VIEWER);
    }

    @Test
    void workspaceAdminsNeedNoShareLookup() {
        given(MemberRole.ADMIN, new Grant(Level.VIEW, true));
        assertThat(role()).contains(MemberRole.ADMIN);
        verify(shares, never()).grant(anyLong(), any(), anyLong(), anyLong());
    }

    @Test
    void requireIsA404WithoutAccessAndA403WithTooLittle() {
        given(null, null);
        assertThatThrownBy(() -> access.require(USER, ItemType.REPORT, 5, 9, MemberRole.VIEWER))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo("Report not found");
                });
        given(null, new Grant(Level.VIEW, false));
        assertThatThrownBy(() -> access.require(USER, ItemType.REPORT, 5, 9, MemberRole.CONTRIBUTOR))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status())
                        .isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> access.require(USER, ItemType.REPORT, 5, 9, MemberRole.ADMIN))
                .hasMessageContaining("administrators");
        assertThat(access.require(USER, ItemType.REPORT, 5, 9, MemberRole.VIEWER)).isEqualTo(MemberRole.VIEWER);
    }

    @Test
    void itemTypesParseFromPathSegments() {
        assertThat(ItemType.parse("dashboards")).isEqualTo(ItemType.DASHBOARD);
        assertThat(ItemType.parse("Report")).isEqualTo(ItemType.REPORT);
        assertThat(ItemType.parse(" REPORTS ")).isEqualTo(ItemType.REPORT);
        assertThat(ItemType.DASHBOARD.label()).isEqualTo("Dashboard");
        assertThat(ItemType.REPORT.column()).isEqualTo("report_id");
        assertThatThrownBy(() -> ItemType.parse("datasets")).isInstanceOf(ApiException.class)
                .hasMessageContaining("Only dashboards and reports");
        assertThatThrownBy(() -> ItemType.parse(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void tokensAreRandomPrefixedAndHashed() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            String token = SecretTokens.generate(SecretTokens.LINK_PREFIX);
            assertThat(SecretTokens.wellFormed(token, SecretTokens.LINK_PREFIX)).isTrue();
            assertThat(SecretTokens.wellFormed(token, SecretTokens.EMBED_PREFIX)).isFalse();
            assertThat(seen.add(token)).isTrue();
        }
        String token = SecretTokens.generate(SecretTokens.EMBED_PREFIX);
        assertThat(SecretTokens.hash(token)).hasSize(64).matches("[0-9a-f]{64}").isEqualTo(SecretTokens.hash(token))
                .isNotEqualTo(token);
        assertThat(SecretTokens.wellFormed(null, "ebe_")).isFalse();
        assertThat(SecretTokens.wellFormed("ebe_short", "ebe_")).isFalse();
        assertThat(SecretTokens.wellFormed("ebe_" + "a".repeat(42) + "!", "ebe_")).isFalse();
    }
}
