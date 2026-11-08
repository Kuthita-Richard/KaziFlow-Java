package com.kaziflow.analytics;

import java.sql.SQLException;

/**
 * "Show me the rows behind this number". {@code query(limit)} returns at most {@code limit} rows (limit &lt;= 0 means all of them);
 * the screen asks for a bounded number so a huge period still opens at once, and the export asks for everything.
 */
public record Drill(String title, Query query) {
    @FunctionalInterface public interface Query { TableData run(int limit) throws SQLException; }

    /** Rows shown on screen before the drill-down says "showing the first N". */
    public static final int SCREEN_LIMIT = 5000;
}
