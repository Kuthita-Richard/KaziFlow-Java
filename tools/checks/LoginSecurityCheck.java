import com.kaziflow.dao.UserDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.security.LoginSecurity;
import com.kaziflow.services.AIService;
import com.kaziflow.services.MpesaService;
import com.kaziflow.utils.SceneManager;
import com.kaziflow.utils.SessionManager;
import javafx.application.Platform;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;

/** Lockout, password rule, idle sign-out, AI permission and the M-Pesa callback setting. */
public class LoginSecurityCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }
    static void sql(String s) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }

    public static void main(String[] args) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry registry = ModuleRegistry.getInstance();
        registry.init();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            com.kaziflow.services.PermissionGroupSetup.seed(c, registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList());
        }
        UserDAO dao = new UserDAO();
        String email = "admin@kaziflow.co.ke", right = "admin123";

        check("defaults", LoginSecurity.setting(LoginSecurity.MAX_ATTEMPTS) == 5 && LoginSecurity.setting(LoginSecurity.LOCK_MINUTES) == 15
                && LoginSecurity.setting(LoginSecurity.MIN_LENGTH) == 8 && LoginSecurity.setting(LoginSecurity.IDLE_MINUTES) == 30);
        for (int i = 0; i < 4; i++) dao.authenticate(email, "wrong");
        check("4 wrong: not locked", LoginSecurity.lockedMinutes(email, Instant.now()) == 0);
        check("success clears the count", dao.authenticate(email, right) != null);
        for (int i = 0; i < 4; i++) dao.authenticate(email, "wrong");
        check("4 more wrong: still not locked", LoginSecurity.lockedMinutes(email, Instant.now()) == 0);
        dao.authenticate("  ADMIN@kaziflow.co.ke ".trim(), "wrong");
        check("5th wrong locks for 15 minutes (other capitals count too)", LoginSecurity.lockedMinutes(email, Instant.now()) == 15);
        check("locked: the right password is refused", dao.authenticate(email, right) == null);
        Instant later = Instant.now().plus(Duration.ofMinutes(16));
        check("lock ends", LoginSecurity.lockedMinutes(email, later) == 0);
        LoginSecurity.failed(email, later);
        check("after a lock the count restarts", LoginSecurity.lockedMinutes(email, later) == 0);
        LoginSecurity.failed(email, later);
        check("after a lock a second slip does not lock again", LoginSecurity.lockedMinutes(email, later) == 0);
        LoginSecurity.succeeded(email);
        check("unlocked: signs in", dao.authenticate(email, right) != null);
        for (int i = 0; i < 5; i++) dao.authenticate("nobody@x", "wrong");
        check("unknown email is treated the same", LoginSecurity.lockedMinutes("nobody@x", Instant.now()) == 15);

        LoginSecurity.save(LoginSecurity.MAX_ATTEMPTS, 3);
        for (int i = 0; i < 3; i++) dao.authenticate("other@x", "wrong");
        check("the number of attempts is a setting", LoginSecurity.lockedMinutes("other@x", Instant.now()) == 15);
        LoginSecurity.save(LoginSecurity.MIN_LENGTH, 4);
        check("minimum length cannot go below 8", LoginSecurity.setting(LoginSecurity.MIN_LENGTH) == 8);

        check("password: short", "Password must be at least 8 characters.".equals(LoginSecurity.passwordProblem("abc1234")));
        check("password: letters only", "Password must contain both letters and numbers.".equals(LoginSecurity.passwordProblem("abcdefgh")));
        check("password: digits only", "Password must contain both letters and numbers.".equals(LoginSecurity.passwordProblem("12345678")));
        check("password: acceptable", LoginSecurity.passwordProblem("abcd1234") == null);

        check("idle: before", !LoginSecurity.idleExpired(0, 59_999, 1));
        check("idle: at", LoginSecurity.idleExpired(0, 60_000, 1));
        check("idle: 0 means never", !LoginSecurity.idleExpired(0, Long.MAX_VALUE, 0));

        SessionManager.getInstance().login(dao.authenticate(email, right));
        check("ai: administrator allowed", AIService.allowed());
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('N','n@x','" + org.mindrot.jbcrypt.BCrypt.hashpw("abcd1234", org.mindrot.jbcrypt.BCrypt.gensalt(4)) + "',3,'active')");
        SessionManager.getInstance().login(dao.authenticate("n@x", "abcd1234"));
        check("ai: other staff are not", !AIService.allowed());
        check("ai: the call itself is refused", "You do not have permission to use the AI assistant.".equals(AIService.getInstance().chat("hi", "key")));
        String source = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/com/kaziflow/services/AIService.java"));
        check("ai: no login details in the prompt", !source.contains(right) && !source.contains("Default login"));

        for (String[] kv : new String[][]{{"mpesa_consumer_key", "k"}, {"mpesa_consumer_secret", "s"}, {"mpesa_till_number", "1"}})
            sql("INSERT OR REPLACE INTO settings(key,value) VALUES('" + kv[0] + "','" + kv[1] + "')");
        MpesaService mpesa = MpesaService.getInstance();
        mpesa.loadCredentials();
        String[] error = {null};
        mpesa.stkPush("0711222333", 1, "T", ok -> {}, e -> error[0] = e);
        check("mpesa: refuses without a callback address (" + error[0] + ")", error[0] != null && error[0].startsWith("Set the M-Pesa callback address"));

        if (args.length > 0) { System.out.println(passed + " passed, " + failed + " failed"); System.exit(failed == 0 ? 0 : 1); }   // "quick": skip the 90 s part

        // A real idle sign-out in the real window, with the shortest setting.
        SessionManager.getInstance().login(dao.authenticate(email, right));
        LoginSecurity.save(LoginSecurity.IDLE_MINUTES, 1);
        var shown = new java.util.concurrent.CountDownLatch(1);
        javafx.stage.Stage[] stage = new javafx.stage.Stage[1];
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            stage[0] = new javafx.stage.Stage();
            SceneManager.getInstance().init(stage[0]);
            SceneManager.getInstance().showMainApp();
            stage[0].show();
            shown.countDown();
        });
        shown.await();
        Thread.sleep(45_000);
        check("idle sign-out: still signed in after 45 s", SessionManager.getInstance().getCurrentUser() != null);
        Thread.sleep(45_000);
        check("idle sign-out: signed out after the minute", SessionManager.getInstance().getCurrentUser() == null);

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
