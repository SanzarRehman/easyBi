package com.easybi.ingest.google;

import java.net.URI;
import java.util.Set;

/**
 * The only Google endpoints EasyBI calls: the Sheets CSV export, the Sheets API, the BigQuery API and the OAuth token
 * endpoint. They are fixed in code (never taken from settings or from a key file), so no setting can point a request
 * elsewhere. Tests use their own copy pointing at a local stub.
 */
public record GoogleEndpoints(URI docs, URI sheets, URI bigquery, URI token) {

    public static final GoogleEndpoints GOOGLE = new GoogleEndpoints(URI.create("https://docs.google.com"),
            URI.create("https://sheets.googleapis.com"), URI.create("https://bigquery.googleapis.com"),
            URI.create("https://oauth2.googleapis.com/token"));

    /** Host names of the endpoints (lower case). */
    public Set<String> hosts() {
        return Set.of(docs.getHost(), sheets.getHost(), bigquery.getHost(), token.getHost());
    }
}
