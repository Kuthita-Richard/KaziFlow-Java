import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.network.*;
import com.kaziflow.services.NumberSequence;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.Base64;
import javax.net.ssl.SSLSocket;

/** LAN mode: outsiders get nothing; a paired computer works through the real DAOs; dangerous SQL is refused. */
public class NetworkSecurityCheck {
    static int passed, failed;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + name); }

    static String refusedWith(Callable c) {
        try { c.run(); return "(allowed)"; } catch (Exception e) { return String.valueOf(e.getMessage()); }
    }
    interface Callable { void run() throws Exception; }

    static int count(String table) throws Exception {
        try (Connection c = DatabaseManager.getInstance().getLocalConnection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + table)) { rs.next(); return rs.getInt(1); }
    }

    /** Sends raw lines and returns the first reply, or "(closed)". */
    static String raw(Socket s, String... lines) {
        try (s) {
            s.setSoTimeout(4000);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
            for (String l : lines) out.println(l);
            String r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
            return r == null ? "(closed)" : r;
        } catch (IOException e) { return "(closed)"; }
    }

    static String sqlRequest(String op, String sql) {
        NetProtocol.Request r = new NetProtocol.Request();
        r.op = op; r.sql = sql;
        return r.toJson();
    }

    public static void main(String[] args) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();

        LanSecurity.ServerIdentity id = LanSecurity.server();
        String code = id.joinCode();
        LanSecurity.JoinCode parsed = LanSecurity.decode(code);
        check("code: 13 groups of 4", code.matches("([A-HJ-NP-Z2-9]{4}-){12}[A-HJ-NP-Z2-9]{4}"));
        check("code: round trip", LanSecurity.encode(parsed.pin(), parsed.key()).equals(code));
        check("code: key survives the round trip", java.util.Arrays.equals(parsed.key(), id.key()));
        check("code: spaces and lower case accepted", java.util.Arrays.equals(LanSecurity.decode(code.toLowerCase().replace('-', ' ')).key(), id.key()));
        check("code: stable across loads", LanSecurity.server().joinCode().equals(code));
        check("code: empty", refusedWith(() -> LanSecurity.decode("")).startsWith("Enter the connection code"));
        check("code: short", refusedWith(() -> LanSecurity.decode("ABCD")).contains("this one has 4"));
        check("code: bad character", refusedWith(() -> LanSecurity.decode("1" + code.replace("-", "").substring(1))).contains("cannot contain '1'"));

        NetworkServer server = new NetworkServer(0);
        server.start();
        int port = server.getLocalPort();
        check("server: started", server.isRunning() && port > 0);

        int before = count("customers");
        String attack = sqlRequest(NetProtocol.OP_EXECUTE_UPDATE, "INSERT INTO customers (name) VALUES ('intruder')");
        String r1 = raw(new Socket("127.0.0.1", port), attack);
        check("outsider: plain TCP gets no database reply", !r1.contains("\"ok\":true"));
        String r2 = raw(LanSecurity.client(parsed.pin()).getSocketFactory().createSocket("127.0.0.1", port), attack, attack);
        check("outsider: TLS without the key is refused", r2.contains("Not authorised"));
        String wrongKey = Base64.getEncoder().encodeToString(new byte[16]);
        String r3 = raw(LanSecurity.client(parsed.pin()).getSocketFactory().createSocket("127.0.0.1", port), sqlRequest(NetProtocol.OP_AUTH, wrongKey), attack);
        check("outsider: wrong key is refused", r3.contains("Not authorised"));
        String r4 = raw(LanSecurity.client(parsed.pin()).getSocketFactory().createSocket("127.0.0.1", port), "x".repeat(20_000));
        check("outsider: oversized first message is dropped", r4.equals("(closed)"));
        NetProtocol.Request padded = new NetProtocol.Request();
        padded.op = NetProtocol.OP_AUTH; padded.sql = Base64.getEncoder().encodeToString(id.key());
        String valid = padded.toJson();
        String r5 = raw(LanSecurity.client(parsed.pin()).getSocketFactory().createSocket("127.0.0.1", port), valid);
        check("login: a normal message is accepted", r5.contains("\"ok\":true"));
        String r6 = raw(LanSecurity.client(parsed.pin()).getSocketFactory().createSocket("127.0.0.1", port), " ".repeat(600) + valid);
        check("login: the same message over 512 characters is dropped", r6.equals("(closed)"));
        Thread.sleep(300);
        check("outsider: nothing was written", count("customers") == before);

        String badKey = LanSecurity.encode(parsed.pin(), new byte[16]);
        check("client: wrong key", refusedWith(() -> new RemoteConnection("127.0.0.1", port, badKey)).contains("Not authorised"));
        String badPin = LanSecurity.encode(new byte[16], parsed.key());
        check("client: wrong computer (pin)", refusedWith(() -> new RemoteConnection("127.0.0.1", port, badPin)).startsWith("Could not make a secure connection"));

        // A paired computer, using the application's own code paths.
        check("client: recovery test accepts the right code", com.kaziflow.views.LanConnectDialog.tryConnect("127.0.0.1", port, code) == null);
        check("client: recovery test reports a missing code", String.valueOf(com.kaziflow.views.LanConnectDialog.tryConnect("127.0.0.1", port, "")).startsWith("Enter the connection code"));
        check("client: recovery test reports a missing host", String.valueOf(com.kaziflow.views.LanConnectDialog.tryConnect(" ", port, code)).startsWith("Enter the host"));
        NetworkConfig cfg = NetworkConfig.getInstance();
        cfg.setJoinCode(code);
        cfg.save(NetworkConfig.Mode.CLIENT, "127.0.0.1", port, "");
        check("client: code is saved", Files.readString(Path.of(com.kaziflow.utils.AppPaths.dataDir(), "network.properties")).contains(code));
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        check("client: start-up runs with nothing refused (" + server.getRefusedStatements() + ")", server.getRefusedStatements() == 0);
        try (Connection c = DatabaseManager.getInstance().getConnection()) { check("client: really remote", c instanceof RemoteConnection); }
        com.kaziflow.dao.CustomerDAO dao = new com.kaziflow.dao.CustomerDAO();
        check("client: saves a customer", dao.save("Lan Customer", "0700000001", "", "") && count("customers") == before + 1);
        check("client: reads it back", dao.search("Lan Customer").size() == 1);
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            c.setAutoCommit(false);
            String a = NumberSequence.next(c, NumberSequence.DocType.DISPATCH_TASK);
            String b = NumberSequence.next(c, NumberSequence.DocType.DISPATCH_TASK);
            c.commit();
            check("client: numbering in a transaction (" + a + ", " + b + ")", a.equals("TSK-0001") && b.equals("TSK-0002"));
        }
        check("client: nothing refused after real use", server.getRefusedStatements() == 0);

        Path stolen = Path.of(System.getProperty("user.home"), "stolen.db");
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement s = c.createStatement()) {
            check("wire: ATTACH", refusedWith(() -> s.execute("ATTACH DATABASE '" + stolen + "' AS x")).contains("ATTACH is not allowed"));
            check("wire: no file was created", !Files.exists(stolen));
            check("wire: DROP TABLE", refusedWith(() -> s.executeUpdate("DROP TABLE customers")).contains("not allowed over the network: DROP TABLE"));
            check("wire: stacked statements", refusedWith(() -> s.execute("SELECT 1; DELETE FROM customers")).contains("Only one statement"));
            check("wire: table still intact", count("customers") == before + 1);
        }

        try (RemoteConnection c = new RemoteConnection("127.0.0.1", port, code)) {
            c.setAutoCommit(false);
            try (PreparedStatement p = c.prepareStatement("INSERT INTO customers (name) VALUES (?)")) { p.setString(1, "half done"); p.executeUpdate(); }
        }
        Thread.sleep(300);
        check("disconnect: uncommitted work is rolled back", count("customers") == before + 1);

        for (String ok : new String[]{"SELECT 'attach; drop' AS t", "SELECT 1;", "-- vacuum\nSELECT 1", "UPDATE t SET a='x;y'", "BEGIN IMMEDIATE",
                "CREATE TABLE IF NOT EXISTS t (a)", "CREATE UNIQUE INDEX IF NOT EXISTS i ON t(a)", "ALTER TABLE t ADD COLUMN b TEXT",
                "DROP INDEX IF EXISTS i", "PRAGMA table_info(customers)", "PRAGMA foreign_keys = ON", "PRAGMA journal_mode = WAL"})
            check("guard allows: " + ok.replace('\n', ' '), SqlGuard.refusal(ok) == null);
        for (String no : new String[]{"VACUUM INTO '/tmp/x'", "/* a */ ATTACH 'x' AS y", "DETACH y", "SELECT load_extension('x')", "PRAGMA foreign_keys = OFF",
                "PRAGMA writable_schema = ON", "PRAGMA journal_mode = DELETE", "DROP TABLE t", "ALTER TABLE t RENAME TO u", "ALTER TABLE t DROP COLUMN a",
                "CREATE TRIGGER x AFTER INSERT ON t BEGIN SELECT 1; END", "CREATE VIEW v AS SELECT 1", "SELECT 1 -- x\n; DELETE FROM t", "REINDEX", "SELECT 'open"})
            check("guard refuses: " + no.replace('\n', ' '), SqlGuard.refusal(no) != null);

        LanSecurity.create();
        String fresh = LanSecurity.server().joinCode();
        server.stop();
        NetworkServer again = new NetworkServer(0);
        again.start();
        check("new code: differs", !fresh.equals(code));
        check("new code: old one no longer connects", !refusedWith(() -> new RemoteConnection("127.0.0.1", again.getLocalPort(), code)).equals("(allowed)"));
        check("new code: new one connects", refusedWith(() -> new RemoteConnection("127.0.0.1", again.getLocalPort(), fresh).close()).equals("(allowed)"));
        again.stop();

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
