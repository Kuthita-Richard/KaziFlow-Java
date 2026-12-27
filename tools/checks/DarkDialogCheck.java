import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.utils.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/**
 * Dark mode in pop-up windows. Opens Custom Modules and every no-argument Settings dialog, and fails on a large pale
 * panel or text under 3:1. Also fails if a screen has a pale or dark-ink colour typed in, which dark mode cannot reach.
 */
public class DarkDialogCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }

    static double lum(Color c) {
        double[] v = {c.getRed(), c.getGreen(), c.getBlue()};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= 0.03928 ? v[i] / 12.92 : Math.pow((v[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2];
    }
    static Color fill(Node n) {
        if (n instanceof Region r && r.getBackground() != null) {
            var f = r.getBackground().getFills();
            for (int i = f.size() - 1; i >= 0; i--) if (f.get(i).getFill() instanceof Color c && c.getOpacity() > 0.5) return c;
        }
        return null;
    }
    static void scan(Node n, List<String> out) {
        if (!n.isVisible() || n.isDisabled()) return;
        Color own = fill(n);
        if (own != null && lum(own) > 0.6 && n.getLayoutBounds().getWidth() * n.getLayoutBounds().getHeight() > 20_000)
            out.add("pale panel " + n.getClass().getSimpleName() + " " + own.toString().substring(2, 8));
        if (n instanceof Labeled l && l.getText() != null && l.getText().strip().length() > 1 && l.getTextFill() instanceof Color fg) {
            Color bg = null;
            for (Node p = n; p != null && bg == null; p = p.getParent()) bg = fill(p);
            if (bg != null) {
                double a = lum(fg), b = lum(bg);
                if ((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) < 3) out.add("unreadable \"" + l.getText() + "\"");
            }
        }
        if (n instanceof ScrollPane sp && sp.getContent() != null) scan(sp.getContent(), out);
        if (n instanceof Parent p) p.getChildrenUnmodifiable().forEach(c -> scan(c, out));
    }

    public static void main(String[] args) throws Exception {
        java.util.regex.Pattern hex = java.util.regex.Pattern.compile("\"[^\"\\n]*?(#[0-9a-fA-F]{6})");
        Set<String> banned = Set.of("#f8fafc", "#f1f5f9", "#e2e8f0", "#f0f8ff", "#fbfdff", "#ffffff", "#1e293b", "#475569", "#64748b", "#102a4c", "#35496a");
        List<String> typed = new ArrayList<>();
        try (var files = Files.walk(Path.of("src/main/java/com/kaziflow"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String p = f.toString().replace('\\', '/');
                if (p.contains("/services/") || p.contains("/dao/") || p.endsWith("CustomReportHtml.java")) continue;
                for (String line : Files.readAllLines(f)) {
                    if (line.contains("fixed:")) continue;   // deliberately the same in both themes
                    var m = hex.matcher(line);
                    while (m.find()) if (banned.contains(m.group(1).toLowerCase())) typed.add(f.getFileName() + " " + m.group(1));
                }
            }
        }
        check("source: no typed-in surface or ink colours " + typed.stream().limit(5).toList(), typed.isEmpty());

        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry registry = ModuleRegistry.getInstance();
        registry.init();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            com.kaziflow.services.PermissionGroupSetup.seed(c, registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList());
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT id, name FROM users WHERE email='admin@kaziflow.co.ke'")) {
                r.next();
                User u = new User(); u.setId(r.getInt(1)); u.setName(r.getString(2)); SessionManager.getInstance().login(u);
            }
        }
        var done = new java.util.concurrent.CountDownLatch(1);
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            ThemeManager.getInstance().setTheme(ThemeManager.Theme.DARK);
            ThemeManager.getInstance().styleDialogs();
            Stage main = new Stage();
            main.setScene(new Scene(new javafx.scene.layout.StackPane(), 900, 700));
            main.show();
            var settings = new com.kaziflow.views.SettingsView();
            Deque<Map.Entry<String, Runnable>> queue = new ArrayDeque<>();
            queue.add(Map.entry("CustomModules", () -> com.kaziflow.custom.CustomModuleBuilderView.showDialog(main)));
            Arrays.stream(com.kaziflow.views.SettingsView.class.getDeclaredMethods())
                    .filter(m -> m.getName().matches("show\\w+Dialog") && m.getParameterCount() == 0)
                    .sorted(Comparator.comparing(java.lang.reflect.Method::getName))
                    .forEach(m -> queue.add(Map.entry(m.getName(), () -> {
                        try { m.setAccessible(true); m.invoke(settings); } catch (Exception e) { System.out.println("could not open " + m.getName() + ": " + e.getCause()); }
                    })));
            next(queue, main, done);
        });
        if (!done.await(80, java.util.concurrent.TimeUnit.SECONDS)) check("finished in time", false);
        ThemeManager.getInstance().setTheme(ThemeManager.Theme.LIGHT);
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    /** Dialogs block in showAndWait, so the measuring is queued first and runs inside the dialog's own event loop. */
    static void next(Deque<Map.Entry<String, Runnable>> queue, Stage main, java.util.concurrent.CountDownLatch done) {
        var item = queue.poll();
        if (item == null) { done.countDown(); return; }
        var wait = new javafx.animation.PauseTransition(javafx.util.Duration.millis(600));
        wait.setOnFinished(e -> {
            try {
                List<Window> open = Window.getWindows().stream().filter(w -> w != main && w.isShowing()).toList();
                if (open.isEmpty()) System.out.println("no window for " + item.getKey());
                for (Window w : open) {
                    Parent root = w.getScene().getRoot();
                    root.applyCss(); root.layout();
                    List<String> out = new ArrayList<>();
                    scan(root, out);
                    check(item.getKey() + " " + out.stream().distinct().limit(4).toList(), out.isEmpty());
                    if (item.getKey().equals("CustomModules")) {
                        WritableImage img = w.getScene().snapshot(null);
                        var b = new java.awt.image.BufferedImage((int) img.getWidth(), (int) img.getHeight(), 2);
                        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) b.setRGB(x, y, img.getPixelReader().getArgb(x, y));
                        javax.imageio.ImageIO.write(b, "png", new java.io.File("/tmp/work/dark-custom.png"));
                    }
                    w.hide();
                }
            } catch (Exception ex) { check(item.getKey() + " " + ex, false); }
            Platform.runLater(() -> next(queue, main, done));
        });
        wait.play();
        Platform.runLater(item.getValue());
    }
}
