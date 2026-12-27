package com.kaziflow.security;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.BusinessInfo;

import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Sign-in rules in one place: lockout after repeated wrong passwords, the rule for new passwords, and how long an
 * unattended till stays signed in. The numbers are settings (Users &amp; Access, Sign-in security).
 */
public final class LoginSecurity {
    private LoginSecurity() {}

    public static final String MAX_ATTEMPTS = "login_max_attempts", LOCK_MINUTES = "login_lock_minutes",
            MIN_LENGTH = "password_min_length", IDLE_MINUTES = "idle_signout_minutes";

    /** A setting held within safe bounds; the default applies when it is unset or not a number. */
    public static int setting(String key) {
        int[] rule = switch (key) {                  // default, lowest, highest
            case MAX_ATTEMPTS -> new int[]{5, 3, 20};
            case LOCK_MINUTES -> new int[]{15, 1, 1440};
            case MIN_LENGTH -> new int[]{8, 8, 64};
            case IDLE_MINUTES -> new int[]{30, 0, 720};   // 0 = never
            default -> throw new IllegalArgumentException(key);
        };
        try { return Math.max(rule[1], Math.min(rule[2], Integer.parseInt(BusinessInfo.get(key, String.valueOf(rule[0]))))); }
        catch (NumberFormatException e) { return rule[0]; }
    }

    public static void save(String key, int value) throws SQLException {
        try (Connection c = DatabaseManager.getInstance().getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            ps.setString(1, key);
            ps.setString(2, String.valueOf(value));
            ps.executeUpdate();
        }
    }

    /** Null when the password is acceptable, otherwise what is wrong. Applies to new passwords only. */
    public static String passwordProblem(String password) {
        int min = setting(MIN_LENGTH);
        if (password == null || password.length() < min) return "Password must be at least " + min + " characters.";
        if (password.chars().noneMatch(Character::isLetter) || password.chars().noneMatch(Character::isDigit))
            return "Password must contain both letters and numbers.";
        return null;
    }

    private static void ensureTable(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS login_attempts (email TEXT PRIMARY KEY, failures INTEGER NOT NULL, locked_until INTEGER NOT NULL)");
        }
    }

    private static String norm(String email) { return email == null ? "" : email.trim().toLowerCase(Locale.ROOT); }

    /** Whole minutes (rounded up) before this email may try again; 0 when it may try now. */
    public static long lockedMinutes(String email, Instant now) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            ensureTable(c);
            try (PreparedStatement ps = c.prepareStatement("SELECT locked_until FROM login_attempts WHERE email=?")) {
                ps.setString(1, norm(email));
                ResultSet r = ps.executeQuery();
                if (!r.next()) return 0;
                long left = r.getLong(1) - now.getEpochSecond();
                return left <= 0 ? 0 : (left + 59) / 60;
            }
        } catch (SQLException e) {
            System.err.println("[LoginSecurity] cannot read attempts: " + e.getMessage());
            return 1;   // refuse rather than allow unlimited guessing
        }
    }

    /** Counts a wrong password. Unknown emails are counted too, so the answer does not reveal which accounts exist. */
    public static void failed(String email, Instant now) {
        int max = setting(MAX_ATTEMPTS);
        long until = now.plus(Duration.ofMinutes(setting(LOCK_MINUTES))).getEpochSecond();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            ensureTable(c);
            // One statement, so two quick attempts cannot both read the same count. A finished lock starts again at 1.
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO login_attempts(email,failures,locked_until) VALUES(?,1,0) ON CONFLICT(email) DO UPDATE SET "
                    + "failures = CASE WHEN locked_until > 0 AND locked_until <= ? THEN 1 ELSE failures + 1 END, "
                    + "locked_until = CASE WHEN locked_until > 0 AND locked_until <= ? THEN 0 WHEN failures + 1 >= ? THEN ? ELSE 0 END")) {
                ps.setString(1, norm(email));
                ps.setLong(2, now.getEpochSecond());
                ps.setLong(3, now.getEpochSecond());
                ps.setInt(4, max);
                ps.setLong(5, until);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            System.err.println("[LoginSecurity] cannot record attempt: " + e.getMessage());
        }
    }

    public static void succeeded(String email) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            ensureTable(c);
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM login_attempts WHERE email=?")) {
                ps.setString(1, norm(email));
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            System.err.println("[LoginSecurity] cannot clear attempts: " + e.getMessage());
        }
    }

    public static boolean idleExpired(long lastActivityMillis, long nowMillis, int minutes) {
        return minutes > 0 && nowMillis - lastActivityMillis >= minutes * 60_000L;
    }
}
