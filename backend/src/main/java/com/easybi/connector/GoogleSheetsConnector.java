package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Google Sheets, imported like a CSV file: one connection per spreadsheet, one table per tab. A sheet shared with
 * "anyone with the link" is read from its CSV export; a private sheet through the Sheets API v4 with a Google service
 * account the sheet is shared with (its JSON key is stored encrypted). Only Google's own hosts are ever contacted.
 * Tables can be refreshed manually or on a schedule.
 */
@Component
public class GoogleSheetsConnector implements ImportConnector {

    public static final String ID = "GOOGLE_SHEETS";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Google Sheets";
    }

    @Override
    public String description() {
        return "Import the tabs of a Google spreadsheet, shared by link or with a service account.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.ONLINE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.IMPORT, ConnectorCapability.REFRESH_SCHEDULE);
    }

    @Override
    public SourceKind sourceKind() {
        return SourceKind.GOOGLE_SHEETS;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                FieldDescriptor.text("spreadsheetUrl", "Spreadsheet URL", true, null,
                        "https://docs.google.com/spreadsheets/d/…/edit (or just the spreadsheet id)"),
                FieldDescriptor.select("access", "Access", "LINK", FieldDescriptor.options(
                        "LINK", "Anyone with the link can view", "SERVICE_ACCOUNT", "Service account"), null),
                FieldDescriptor.password("serviceAccountKey", "Service account key (JSON)", true,
                        "Share the sheet with the service account's e-mail as a viewer.")
                        .when("access", "SERVICE_ACCOUNT"),
                FieldDescriptor.number("timeoutSeconds", "Timeout (seconds)", false, 60L, 1, 300, null).inAdvanced());
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.text("sheet", "Tab name", false, null,
                        "The tab to import, e.g. Sales 2026. Empty: the tab given by its id, else the first tab."),
                FieldDescriptor.number("gid", "Tab id (gid)", false, null, 0, Integer.MAX_VALUE,
                        "The number after gid= in the tab's URL. Empty: from the spreadsheet URL, else the first tab."),
                FileFields.hasHeader());
    }
}
