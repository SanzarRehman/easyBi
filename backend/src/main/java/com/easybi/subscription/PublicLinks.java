package com.easybi.subscription;

import com.easybi.subscription.SubscriptionApi.ItemType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Links to the app in emails, from {@code easybi.public-url} (the address users open, such as
 * https://bi.example.com). Without an absolute address, emails carry no links.
 */
@Component
public class PublicLinks {

    private final String base;

    public PublicLinks(@Value("${easybi.public-url:}") String publicUrl) {
        String url = publicUrl == null ? "" : publicUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        this.base = url.startsWith("https://") || url.startsWith("http://") ? url : null;
    }

    /** The item's page, or null without a public address. */
    public String item(ItemType type, long id) {
        return base == null ? null : base + (type == ItemType.REPORT ? "/reports/" : "/dashboards/") + id;
    }

    /** The page where users manage their subscriptions and routines, or null. */
    public String subscriptions() {
        return base == null ? null : base + "/routines?tab=subscriptions";
    }
}
