import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.modules.ModuleRegistry;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.regex.*;

/** The manual must keep up with the app: modules, permissions, shortcuts, changelog entries and quoted messages. */
public class ManualCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }
    static String doc(String name) throws Exception { return Files.readString(Path.of("docs/manual/" + name)); }

    public static void main(String[] args) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry registry = ModuleRegistry.getInstance();
        registry.init();
        String map = doc("feature-map.md");
        List<String> noModule = new ArrayList<>();
        for (var m : registry.getAllAvailableModules()) {
            try { m.onLoad(); } catch (Exception e) { System.out.println("onLoad " + m.getId() + ": " + e.getMessage()); }
            if (!map.contains("| " + m.getLabel() + " |")) noModule.add(m.getLabel());
        }
        check("every module is in the feature map " + noModule, noModule.isEmpty());

        com.kaziflow.services.AIService.allowed();
        com.kaziflow.services.LeaveService.ensureTables();
        String admin = doc("admin-guide.md");
        List<String> noPerm = new ArrayList<>();
        int perms = 0;
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT * FROM permission_actions")) {
            while (r.next()) { perms++; if (!admin.contains("| " + r.getString(2) + " |")) noPerm.add(r.getString(2)); }
        }
        check("every permission (" + perms + ") is in the admin guide " + noPerm, perms > 5 && noPerm.isEmpty());

        String scene = Files.readString(Path.of("src/main/java/com/kaziflow/utils/SceneManager.java"));
        String quick = doc("quick-reference.md");
        Matcher k = Pattern.compile("case (\\w+) -> \\{ if \\(ctrl\\)").matcher(scene);
        List<String> noKey = new ArrayList<>();
        int keys = 0;
        while (k.find()) { keys++; if (!quick.contains("Ctrl+" + k.group(1) + " ")) noKey.add("Ctrl+" + k.group(1)); }
        check("every Ctrl shortcut (" + keys + ") is in the quick reference " + noKey, keys > 0 && noKey.isEmpty());

        String changes = doc("CHANGES.md");
        List<String> noChange = new ArrayList<>();
        try (var files = Files.list(Path.of("docs/changelog"))) {
            for (Path f : files.toList()) {
                String n = f.getFileName().toString();
                if (n.startsWith("v12.") && !changes.contains("changelog/" + n)) noChange.add(n);
            }
        }
        check("every changelog entry since v12 is recorded " + noChange, noChange.isEmpty());

        StringBuilder source = new StringBuilder();
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) source.append(Files.readString(f));
        }
        List<String> stale = new ArrayList<>();
        for (String line : doc("troubleshooting.md").split("\n")) {
            if (!line.startsWith("| ") || line.startsWith("| You see") || line.startsWith("|---")) continue;
            String quoted = line.split("\\|")[1].trim().split("…|\\(|N minute")[0].trim();
            if (!source.toString().contains(quoted)) stale.add(quoted);
        }
        check("every quoted message exists in the code " + stale, stale.isEmpty());

        try (var files = Files.list(Path.of("docs/manual"))) {
            String index = doc("README.md");
            check("the index links every page", files.map(f -> f.getFileName().toString()).filter(n -> !n.equals("README.md")).allMatch(index::contains));
        }
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
