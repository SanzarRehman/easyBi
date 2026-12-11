package com.easybi.ingest;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits and safety settings of imported sources ({@code easybi.connectors.*}). */
@ConfigurationProperties("easybi.connectors")
public record IngestProperties(Files files, Import imports, Api api, Refresh refresh) {

    public IngestProperties {
        files = files == null ? new Files(null, null, null) : files;
        imports = imports == null ? new Import(null, null, null, null) : imports;
        api = api == null ? new Api(null, null, null, null, null) : api;
        refresh = refresh == null ? new Refresh(null, null) : refresh;
    }

    /** Uploaded files: kept in {@code tempDir} only until imported or {@code uploadTtlMinutes} old. */
    public record Files(Integer maxUploadMb, String tempDir, Integer uploadTtlMinutes) {
        public Files {
            maxUploadMb = maxUploadMb == null ? 100 : Math.max(1, maxUploadMb);
            tempDir = tempDir == null || tempDir.isBlank()
                    ? Path.of(System.getProperty("java.io.tmpdir"), "easybi-uploads").toString() : tempDir;
            uploadTtlMinutes = uploadTtlMinutes == null ? 60 : Math.max(1, uploadTtlMinutes);
        }
    }

    /** {@code maxRows} and {@code maxColumns} per table; {@code sampleRows} read for type detection. */
    public record Import(Long maxRows, Integer maxColumns, Integer sampleRows, Integer previewRows) {
        public Import {
            maxRows = maxRows == null ? 5_000_000L : Math.max(1, maxRows);
            maxColumns = maxColumns == null ? 1000 : Math.clamp(maxColumns, 1, 1600);
            sampleRows = sampleRows == null ? 1000 : Math.clamp(sampleRows, 10, 100_000);
            previewRows = previewRows == null ? 50 : Math.clamp(previewRows, 1, 500);
        }
    }

    /**
     * REST APIs. Hosts resolving to loopback, link-local (incl. 169.254.169.254) or private addresses are refused
     * unless listed in {@code allowedHosts} ({@code api.corp.example} or {@code *.corp.example}) or
     * {@code allowPrivateNetworks} is true.
     */
    public record Api(String allowedHosts, Boolean allowPrivateNetworks, Integer maxResponseMb, Integer maxPages,
                      Integer maxRedirects) {
        public Api {
            allowedHosts = allowedHosts == null ? "" : allowedHosts;
            allowPrivateNetworks = allowPrivateNetworks != null && allowPrivateNetworks;
            maxResponseMb = maxResponseMb == null ? 20 : Math.max(1, maxResponseMb);
            maxPages = maxPages == null ? 1000 : Math.max(1, maxPages);
            maxRedirects = maxRedirects == null ? 5 : Math.clamp(maxRedirects, 0, 20);
        }

        public List<String> allowedHostList() {
            return Arrays.stream(allowedHosts.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }

    public record Refresh(Long pollMillis, Long initialDelayMillis) {
        public Refresh {
            pollMillis = pollMillis == null ? 60_000L : pollMillis;
            initialDelayMillis = initialDelayMillis == null ? 60_000L : initialDelayMillis;
        }
    }
}
