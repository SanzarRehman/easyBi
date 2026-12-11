package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** CSV and other delimited text files, uploaded and imported into the managed data store. One file, one table. */
@Component
public class CsvConnector implements ImportConnector {

    public static final String ID = "CSV";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Text / CSV";
    }

    @Override
    public String description() {
        return "Upload comma, semicolon, tab or pipe separated files. Each file becomes a table.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.FILE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.IMPORT);
    }

    @Override
    public SourceKind sourceKind() {
        return SourceKind.CSV;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return FileFields.none();
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.file("file", "File", ".csv, .tsv or .txt"),
                FieldDescriptor.select("delimiter", "Delimiter", "auto", FieldDescriptor.options(
                        "auto", "Detect", ",", "Comma", ";", "Semicolon", "\t", "Tab", "|", "Pipe"), null),
                FileFields.hasHeader(),
                FieldDescriptor.select("encoding", "Encoding", "UTF-8", FieldDescriptor.options(
                        "UTF-8", "UTF-8", "UTF-16", "UTF-16", "ISO-8859-1", "Latin-1 (ISO-8859-1)",
                        "windows-1252", "Windows-1252", "windows-1251", "Windows-1251 (Cyrillic)"),
                        "A byte order mark in the file wins over this setting."),
                FieldDescriptor.text("quoteChar", "Quote character", false, "\"", null).inAdvanced(),
                FieldDescriptor.select("decimalSeparator", "Decimal separator", ".", FieldDescriptor.options(
                        ".", "Point (1234.56)", ",", "Comma (1234,56)"), null),
                FileFields.dateFormats(),
                FieldDescriptor.number("skipRows", "Rows to skip", false, 0L, 0, 1000,
                        "Lines before the header (titles, notes).").inAdvanced(),
                FileFields.invalidValues());
    }
}
