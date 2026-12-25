package com.kaziflow.network;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.Reader;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLServerSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * NetworkServer — the "LAN server mode" host side (Phase 10D, secured in v12.7).
 *
 * TLS only. A session must send the connection code's key before anything else, and no database connection is opened
 * until it has. Each statement then passes {@link SqlGuard}. Each client session has its own JDBC connection, so
 * transactions behave as they do locally. A paired computer is TRUSTED with the business data: screen permissions are
 * enforced by the app on that computer, not here.
 */
public class NetworkServer {

    private static final int MAX_SESSIONS = 64;
    private static final int LOGIN_LINE = 512, SESSION_LINE = 4 * 1024 * 1024;
    private static final int LOGIN_TIMEOUT_MS = 10_000, IDLE_TIMEOUT_MS = 10 * 60_000;

    private final int port;
    private ServerSocket serverSocket;
    private byte[] key;
    private volatile boolean running = false;
    private final Semaphore sessions = new Semaphore(MAX_SESSIONS);
    private final AtomicInteger refusedStatements = new AtomicInteger();

    public NetworkServer(int port) { this.port = port; }

    /** Binds before returning. If TLS cannot be set up the server does not start: there is no unencrypted fallback. */
    public synchronized void start() {
        if (running) return;
        try {
            LanSecurity.ServerIdentity id = LanSecurity.server();
            key = id.key();
            SSLServerSocket s = (SSLServerSocket) id.context().getServerSocketFactory().createServerSocket(port);
            s.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
            serverSocket = s;
        } catch (Exception e) {
            System.err.println("[NetworkServer] NOT started: " + e.getMessage());
            return;
        }
        running = true;
        Thread acceptThread = new Thread(this::acceptLoop, "kaziflow-network-server");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
    }

    public boolean isRunning() { return running; }
    public int getLocalPort() { return serverSocket == null ? -1 : serverSocket.getLocalPort(); }
    public int getRefusedStatements() { return refusedStatements.get(); }

    private void acceptLoop() {
        System.out.println("[NetworkServer] Listening (TLS) on port " + getLocalPort());
        while (running) {
            try {
                Socket client = serverSocket.accept();
                client.setTcpNoDelay(true);
                if (!sessions.tryAcquire()) { client.close(); continue; }
                Thread t = new Thread(() -> {
                    try { handleClient(client); } finally { sessions.release(); }
                }, "kaziflow-client-" + client.getRemoteSocketAddress());
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) System.err.println("[NetworkServer] Accept error: " + e.getMessage());
            }
        }
    }

    /** One line of at most max characters, or null at end of stream. readLine() alone would buffer without limit. */
    private static String readLine(Reader in, int max) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') return b.toString();
            if (b.length() >= max) throw new IOException("message too long");
            if (c != '\r') b.append((char) c);
        }
        return null;
    }

    private static void reply(PrintWriter out, boolean ok, String error) {
        NetProtocol.Response r = new NetProtocol.Response();
        r.ok = ok;
        r.error = error;
        out.println(r.toJson());
    }

    private void handleClient(Socket socket) {
        try (socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(new java.io.OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
            socket.setSoTimeout(LOGIN_TIMEOUT_MS);
            String line = readLine(in, LOGIN_LINE);
            if (line == null) return;
            NetProtocol.Request auth = NetProtocol.Request.fromJson(line);
            if (!NetProtocol.OP_AUTH.equals(auth.op) || auth.sql == null || !MessageDigest.isEqual(
                    auth.sql.getBytes(StandardCharsets.UTF_8), Base64.getEncoder().encode(key))) {
                Thread.sleep(500);
                reply(out, false, "Not authorised. Check the connection code on the host computer.");
                System.err.println("[NetworkServer] Refused a connection from " + socket.getRemoteSocketAddress());
                return;
            }
            reply(out, true, null);
            socket.setSoTimeout(IDLE_TIMEOUT_MS);
            // Closing this connection rolls back anything a dropped client left uncommitted.
            try (Connection conn = com.kaziflow.database.DatabaseManager.getInstance().getLocalConnection()) {
                while ((line = readLine(in, SESSION_LINE)) != null) {
                    NetProtocol.Request req = NetProtocol.Request.fromJson(line);
                    out.println(handle(conn, req).toJson());
                    if (NetProtocol.OP_CLOSE.equals(req.op)) break;
                }
            }
        } catch (Exception e) {
            System.err.println("[NetworkServer] Client session ended: " + e.getMessage());
        }
    }

    private NetProtocol.Response handle(Connection conn, NetProtocol.Request req) {
        NetProtocol.Response resp = new NetProtocol.Response();
        try {
            if (NetProtocol.OP_EXECUTE_QUERY.equals(req.op) || NetProtocol.OP_EXECUTE_UPDATE.equals(req.op) || NetProtocol.OP_EXECUTE.equals(req.op)) {
                String refused = SqlGuard.refusal(req.sql);
                if (refused != null) {
                    refusedStatements.incrementAndGet();
                    System.err.println("[NetworkServer] " + refused);
                    resp.ok = false;
                    resp.error = refused;
                    return resp;
                }
            }
            switch (req.op) {
                case NetProtocol.OP_PING -> resp.ok = true;

                case NetProtocol.OP_SET_AUTOCOMMIT -> {
                    conn.setAutoCommit(req.autoCommit != null && req.autoCommit);
                    resp.ok = true;
                }
                case NetProtocol.OP_COMMIT -> { conn.commit(); resp.ok = true; }
                case NetProtocol.OP_ROLLBACK -> { conn.rollback(); resp.ok = true; }
                case NetProtocol.OP_CLOSE -> resp.ok = true;

                case NetProtocol.OP_EXECUTE_QUERY -> {
                    try (PreparedStatement ps = prepare(conn, req)) {
                        ResultSet rs = ps.executeQuery();
                        fillRows(rs, resp);
                        resp.ok = true;
                    }
                }
                case NetProtocol.OP_EXECUTE_UPDATE -> {
                    try (PreparedStatement ps = req.returnGeneratedKeys
                            ? conn.prepareStatement(req.sql, Statement.RETURN_GENERATED_KEYS)
                            : conn.prepareStatement(req.sql)) {
                        bindParams(ps, req.params);
                        resp.updateCount = ps.executeUpdate();
                        if (req.returnGeneratedKeys) {
                            ResultSet keys = ps.getGeneratedKeys();
                            if (keys.next()) resp.generatedKey = keys.getLong(1);
                        }
                        resp.ok = true;
                    }
                }
                case NetProtocol.OP_EXECUTE -> {
                    try (Statement s = conn.createStatement()) {
                        s.execute(req.sql);
                        resp.ok = true;
                    }
                }
                default -> { resp.ok = false; resp.error = "Unknown op: " + req.op; }
            }
        } catch (Exception e) {
            resp.ok = false;
            resp.error = e.getMessage();
        }
        return resp;
    }

    private PreparedStatement prepare(Connection conn, NetProtocol.Request req) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(req.sql);
        bindParams(ps, req.params);
        return ps;
    }

    private void bindParams(PreparedStatement ps, List<NetProtocol.Param> params) throws SQLException {
        if (params == null) return;
        for (int i = 0; i < params.size(); i++) {
            NetProtocol.Param p = params.get(i);
            int idx = i + 1;
            switch (p.t) {
                case "I" -> ps.setInt(idx, ((Number) p.v).intValue());
                case "S" -> ps.setString(idx, (String) p.v);
                case "D" -> ps.setDouble(idx, ((Number) p.v).doubleValue());
                case "N" -> ps.setNull(idx, ((Number) p.v).intValue());
                default -> ps.setObject(idx, p.v);
            }
        }
    }

    private void fillRows(ResultSet rs, NetProtocol.Response resp) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= colCount; i++) columns.add(meta.getColumnLabel(i));
        resp.columns = columns;

        List<List<Object>> rows = new ArrayList<>();
        while (rs.next()) {
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= colCount; i++) row.add(rs.getObject(i));
            rows.add(row);
        }
        resp.rows = rows;
    }
}
