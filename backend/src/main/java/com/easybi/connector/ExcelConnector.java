package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Excel workbooks (.xlsx), read as a stream; one sheet (or range of it) becomes a table. Old .xls is not supported. */
@Component
public class ExcelConnector implements ImportConnector {

    public static final String ID = "EXCEL";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Excel workbook";
    }

    @Override
    public String description() {
        return "Upload .xlsx workbooks and import a sheet, or a range of it, as a table.";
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
        return SourceKind.EXCEL;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return FileFields.none();
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.file("file", "File", ".xlsx (Excel 2007 or later)"),
                FieldDescriptor.text("sheet", "Sheet", false, null, "Empty: the first sheet."),
                FileFields.hasHeader(),
                FieldDescriptor.text("range", "Range", false, null,
                        "Cells to read, e.g. B3:H200, B3:H or B3. The first row of the range is the header."),
                FileFields.dateFormats(),
                FileFields.invalidValues());
    }
}
