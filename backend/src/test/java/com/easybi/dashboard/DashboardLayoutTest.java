package com.easybi.dashboard;

import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardApi.Page;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Dashboard pages: the stored shape, layouts saved before pages, and what a save accepts. */
class DashboardLayoutTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private static Tile tile(String id) {
        return new Tile(id, TileType.TEXT, null, 0, 0, 6, 4, null, "# " + id);
    }

    @Test
    void aLayoutSavedBeforePagesReadsAsOnePage() {
        Layout old = json.readValue("{\"tiles\":[{\"id\":\"a\",\"type\":\"TEXT\",\"x\":0,\"y\":0,\"w\":6,\"h\":4,"
                + "\"markdown\":\"hi\"}]}", Layout.class);
        assertThat(old.pages()).hasSize(1);
        assertThat(old.pages().getFirst().id()).isEqualTo(Layout.FIRST_PAGE_ID);
        assertThat(old.pages().getFirst().name()).isEqualTo(Layout.FIRST_PAGE_NAME);
        assertThat(old.tiles()).extracting(Tile::id).containsExactly("a");
        assertThat(json.readValue("{}", Layout.class).pages()).isEmpty();
    }

    @Test
    void pagesAreWrittenAndReadBackWithoutAFlatTileList() {
        Layout layout = new Layout(List.of(new Page("p1", "Overview", List.of(tile("a"))),
                new Page("p2", "Details", List.of(tile("b"), tile("c")))));
        String text = json.writeValueAsString(layout);
        assertThat(text).contains("\"pages\"").doesNotContain("\"tiles\":[{\"id\":\"a\"},");
        assertThat(json.readTree(text).has("tiles")).as("no flat tile list is stored").isFalse();
        Layout back = json.readValue(text, Layout.class);
        assertThat(back).isEqualTo(layout);
        assertThat(back.tiles()).extracting(Tile::id).containsExactly("a", "b", "c");
        Layout both = json.readValue("{\"pages\":[{\"id\":\"p\",\"name\":\"P\",\"tiles\":[]}],\"tiles\":[{\"id\":"
                + "\"x\",\"type\":\"TEXT\"}]}", Layout.class);
        assertThat(both.tiles()).as("pages win over a flat list").isEmpty();
    }

    @Test
    void pagesAreFoundByIdOrFirstAndTheirTilesReplaced() {
        Layout layout = new Layout(List.of(new Page("p1", "One", List.of(tile("a"))),
                new Page("p2", "Two", List.of())));
        assertThat(layout.page(null).orElseThrow().id()).isEqualTo("p1");
        assertThat(layout.page("p2").orElseThrow().name()).isEqualTo("Two");
        assertThat(layout.page("nope")).isEmpty();
        assertThat(new Layout(null).page(null)).isEmpty();
        Layout changed = layout.withPageTiles("p2", List.of(tile("b")));
        assertThat(changed.page("p2").orElseThrow().tiles()).extracting(Tile::id).containsExactly("b");
        assertThat(changed.page("p1").orElseThrow().tiles()).extracting(Tile::id).containsExactly("a");
        assertThat(new Page("p", "P", null).tiles()).isEmpty();
    }

    @Test
    void savedPagesAreChecked() {
        assertThat(DashboardService.validatePages(null)).isEqualTo(Layout.ofTiles(List.of()));
        assertThat(DashboardService.validatePages(new Layout(List.of()))).isEqualTo(Layout.ofTiles(List.of()));
        assertThat(DashboardService.validatePages(new Layout(List.of(new Page("a_1-B", "  Sales ", List.of()))))
                .pages().getFirst().name()).isEqualTo("Sales");
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(List.of(new Page("bad id", "x",
                List.of()))))).isInstanceOf(ApiException.class).hasMessageContaining("needs an id");
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(List.of(new Page(null, "x",
                List.of()))))).hasMessageContaining("needs an id");
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(List.of(new Page("a", "x", List.of()),
                new Page("a", "y", List.of()))))).hasMessageContaining("Two pages have the id 'a'");
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(List.of(new Page("a", " ",
                List.of()))))).hasMessageContaining("needs a name");
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(List.of(new Page("a", "x".repeat(101),
                List.of()))))).hasMessageContaining("needs a name");
        List<Page> many = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            many.add(new Page("p" + i, "P" + i, List.of()));
        }
        assertThatThrownBy(() -> DashboardService.validatePages(new Layout(many))).hasMessageContaining("at most 20");
    }
}
