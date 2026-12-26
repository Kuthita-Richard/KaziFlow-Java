import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.utils.*;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import java.sql.*;
import java.util.*;

/**
 * Opens every module in the real main window at several widths and lists controls cut off at the right edge (with no
 * sideways scrollbar to reach them). Args: "dark" renders in dark mode; "shots" saves PNGs to /tmp/work.
 */
public class ResponsiveCheck {
    static int seen;
    static final int[] WIDTHS = {1000, 1280, 1700};

    /** Visible leaf controls ending past the window's right edge, ignoring those inside a sideways-scrollable area. */
    static void clipped(Node n, double limit, List<String> out) {
        if (!n.isVisible() || n.getOpacity() == 0) return;
        if (n instanceof ScrollPane sp && sp.getHbarPolicy() != ScrollPane.ScrollBarPolicy.NEVER && !sp.isFitToWidth()) return;
        if (n instanceof TableView || n instanceof ListView) limitCheck(n, limit, out);
        else if (n instanceof ButtonBase || n instanceof TextInputControl || n instanceof ComboBoxBase || n instanceof ChoiceBox || n instanceof Label) limitCheck(n, limit, out);
        else if (n instanceof Parent p) p.getChildrenUnmodifiable().forEach(c -> clipped(c, limit, out));
    }

    static void limitCheck(Node n, double limit, List<String> out) {
        Bounds b = n.localToScene(n.getLayoutBounds());
        if (b.getMaxX() > limit + 1 && b.getWidth() > 0)
            out.add(n.getClass().getSimpleName() + (n instanceof Labeled l ? " \"" + l.getText() + "\"" : "") + " +" + (int) (b.getMaxX() - limit));
        else if ((n instanceof Button || n instanceof Label) && n instanceof Labeled l && !l.isWrapText() && l.getText() != null && l.getText().length() > 1
                && b.getWidth() + 3 < l.prefWidth(-1))
            out.add("squeezed \"" + l.getText() + "\" " + (int) b.getWidth() + "<" + (int) l.prefWidth(-1));
        seen++;
    }

    public static void main(String[] args) throws Exception {
        boolean dark = List.of(args).contains("dark"), shots = List.of(args).contains("shots");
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
        int[] total = {0};
        Platform.startup(() -> {
            try {
                ThemeManager.getInstance().setTheme(dark ? ThemeManager.Theme.DARK : ThemeManager.Theme.LIGHT);
                Stage stage = new Stage();
                SceneManager.getInstance().init(stage);
                SceneManager.getInstance().showMainApp();
                stage.show();
                for (String id : registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList()) {
                    for (int width : WIDTHS) {
                        try {
                            SceneManager.getInstance().navigateTo(id);
                            stage.setMaximized(false);
                            Scene scene = stage.getScene();
                            javafx.scene.layout.Region root = (javafx.scene.layout.Region) scene.getRoot();
                            root.resize(width, 760);
                            for (int i = 0; i < 3; i++) { root.applyCss(); root.layout(); }
                            List<String> out = new ArrayList<>();
                            clipped(root, width, out);
                            if (!out.isEmpty()) { total[0] += out.size(); System.out.println("CLIP " + id + " @" + width + ": " + out.size() + " " + out.subList(0, Math.min(3, out.size()))); }
                            if (shots && width != 1700) {
                                WritableImage w = root.snapshot(null, null);
                                var b = new java.awt.image.BufferedImage((int) w.getWidth(), (int) w.getHeight(), 2);
                                for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) b.setRGB(x, y, w.getPixelReader().getArgb(x, y));
                                javax.imageio.ImageIO.write(b, "png", new java.io.File("/tmp/work/r-" + (dark ? "dark-" : "") + id + "-" + width + ".png"));
                            }
                        } catch (Throwable e) { System.out.println("FAIL " + id + " @" + width + ": " + e); }
                    }
                }
            } catch (Throwable e) { e.printStackTrace(); total[0]++; }
            done.countDown();
        });
        done.await(150, java.util.concurrent.TimeUnit.SECONDS);
        ThemeManager.getInstance().setTheme(ThemeManager.Theme.LIGHT);
        System.out.println("clipped controls: " + total[0] + " of " + seen + " examined");
        System.exit(0);
    }
}
