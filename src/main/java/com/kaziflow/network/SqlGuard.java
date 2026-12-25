package com.kaziflow.network;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What a connected client computer may send. The app's own screens need reads, writes, transactions and the additive
 * schema steps some services run on first use; nothing needs to open other files, rebuild the database, drop a table or
 * change SQLite's safety settings. This limits damage. It does NOT make a paired computer untrusted: it can still read
 * and change business rows.
 */
public final class SqlGuard {
    private SqlGuard() {}

    private static final Pattern PRAGMA_OK = Pattern.compile(
            "PRAGMA (TABLE_INFO ?\\( ?[A-Z0-9_]+ ?\\)|FOREIGN_KEYS ?= ?ON|JOURNAL_MODE ?= ?WAL|BUSY_TIMEOUT ?= ?\\d+) ?");

    /** Returns null when the statement is allowed, else the reason it is refused. */
    public static String refusal(String sql) {
        if (sql == null || sql.isBlank()) return "Empty statement.";
        // Remove comments, and the CONTENT of quoted strings and names, so words inside data are never read as commands.
        StringBuilder bare = new StringBuilder();
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                char end = c == '[' ? ']' : c;
                int j = sql.indexOf(end, i + 1);
                if (j < 0) return "Unfinished quoted text.";
                bare.append(" q ");
                i = j;
            } else if (sql.startsWith("--", i)) {
                int j = sql.indexOf('\n', i);
                i = j < 0 ? sql.length() : j;
                bare.append(' ');
            } else if (sql.startsWith("/*", i)) {
                int j = sql.indexOf("*/", i + 2);
                i = j < 0 ? sql.length() : j + 1;
                bare.append(' ');
            } else bare.append(c);
        }
        String s = bare.toString().replaceAll("\\s+", " ").trim().toUpperCase(java.util.Locale.ROOT);
        while (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
        if (s.indexOf(';') >= 0) return "Only one statement at a time is allowed.";
        List<String> w = new ArrayList<>(List.of(s.split("[^A-Z0-9_]+")));
        w.removeIf(String::isEmpty);
        if (w.isEmpty()) return "Empty statement.";
        for (String banned : new String[]{"ATTACH", "DETACH", "VACUUM", "LOAD_EXTENSION"})
            if (w.contains(banned)) return banned + " is not allowed over the network.";
        String first = w.get(0), second = w.size() > 1 ? w.get(1) : "";
        boolean ok = switch (first) {
            case "SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "REPLACE", "BEGIN", "COMMIT", "END", "ROLLBACK", "SAVEPOINT", "RELEASE" -> true;
            case "CREATE" -> second.equals("TABLE") || second.equals("INDEX") || (second.equals("UNIQUE") && w.size() > 2 && w.get(2).equals("INDEX"));
            case "ALTER" -> second.equals("TABLE") && w.size() > 3 && w.get(3).equals("ADD");
            case "DROP" -> second.equals("INDEX");
            case "PRAGMA" -> PRAGMA_OK.matcher(s).matches();
            default -> false;
        };
        return ok ? null : "This kind of statement is not allowed over the network: " + first + (second.isEmpty() ? "" : " " + second);
    }
}
