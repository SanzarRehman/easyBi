package com.easybi.metadataio;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Metadata import and export limits ({@code easybi.metadata.*}).
 *
 * @param maxImportMb   largest file an import accepts, in MB
 * @param maxImportRows data rows an import accepts (all sheets, or all objects of a bundle, together)
 * @param maxExportRows rows an export may write before it asks to be narrowed down
 */
@ConfigurationProperties("easybi.metadata")
public record MetadataProperties(Integer maxImportMb, Integer maxImportRows, Integer maxExportRows) {

    public MetadataProperties {
        maxImportMb = maxImportMb == null || maxImportMb < 1 ? 20 : Math.min(maxImportMb, 100);
        maxImportRows = maxImportRows == null || maxImportRows < 1 ? 10_000 : maxImportRows;
        maxExportRows = maxExportRows == null || maxExportRows < 1 ? 100_000 : maxExportRows;
    }

    public long maxImportBytes() {
        return maxImportMb * 1024L * 1024L;
    }
}
