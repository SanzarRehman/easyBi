package com.easybi.connector;

/**
 * What a connector type can do. LIVE_QUERY: queried in place, read-only. IMPORT: data is copied into EasyBi's
 * managed data store. REFRESH_SCHEDULE: imported tables can be reloaded on a schedule.
 */
public enum ConnectorCapability { LIVE_QUERY, IMPORT, REFRESH_SCHEDULE }
