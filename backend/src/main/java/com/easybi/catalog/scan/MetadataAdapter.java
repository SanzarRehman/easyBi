package com.easybi.catalog.scan;

/** Reads the structure of the source database into a normalized snapshot (SRC-09). One implementation per engine. */
public interface MetadataAdapter {

    SourceSnapshot readSnapshot(SchemaFilter filter);
}
