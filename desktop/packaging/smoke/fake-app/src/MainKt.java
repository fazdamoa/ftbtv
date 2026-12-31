package app.ftbtv.desktop;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Stand-in for the real app (same main class name) so the packaging can be smoke-tested before/without the real build.
 * Prints what the launcher passed, writes it to %LOCALAPPDATA%\ftbtv-app\smoke-result.txt, then shows a window for a few
 * seconds and returns from main: the process must only exit after the window is disposed (DestroyJavaVM waits for the
 * AWT event thread), which checks the launcher's thread handling.
 */
public class MainKt {
    public static void main(String[] args) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("FTBTV_SMOKE main reached\n");
        for (String k : new String[] {"ftbtv.home", "ftbtv.mpvDir", "ftbtv.launcher", "java.version", "java.home",
                "os.name", "os.arch", "java.class.path", "sun.java.command", "user.dir"}) {
            sb.append(k).append('=').append(System.getProperty(k)).append('\n');
        }
        sb.append("OPENSSL_CONF=").append(System.getenv("OPENSSL_CONF")).append('\n');
        sb.append("args=").append(Arrays.toString(args)).append('\n');
        sb.append("dep=").append(FakeDep.hello()).append('\n');
        String mpv = System.getProperty("ftbtv.mpvDir");
        sb.append("libmpv present=").append(mpv != null && new File(mpv, "libmpv-2.dll").isFile()).append('\n');
        System.out.print(sb);
        System.err.println("FTBTV_SMOKE stderr works");
        String lad = System.getenv("LOCALAPPDATA");
        if (lad != null) {
            Path out = Path.of(lad, "ftbtv-app", "smoke-result.txt");
            Files.createDirectories(out.getParent());
            Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
        }
        if (Arrays.asList(args).contains("--no-gui")) return;
        int seconds = Integer.getInteger("ftbtv.smoke.seconds", 8);
        for (String a : args) if (a.startsWith("--seconds=")) seconds = Integer.parseInt(a.substring(10));
        final int shown = seconds;
        SwingUtilities.invokeLater(() -> {
            JFrame f = new JFrame("ftbtv (packaging smoke test)");
            JLabel l = new JLabel("<html><center>ftbtv packaging smoke test<br>main reached on "
                    + System.getProperty("os.name") + ", Java " + System.getProperty("java.version")
                    + "</center></html>", SwingConstants.CENTER);
            l.setForeground(new Color(0xFF8A3D));
            l.setFont(l.getFont().deriveFont(Font.BOLD, 22f));
            f.getContentPane().setBackground(new Color(0x1D2140));
            f.getContentPane().add(l, BorderLayout.CENTER);
            f.setSize(640, 360);
            f.setLocation(40, 40);
            f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            f.setVisible(true);
            System.out.println("FTBTV_SMOKE window shown");
            Timer t = new Timer(shown * 1000, e -> {
                System.out.println("FTBTV_SMOKE window closing");
                f.dispose();
            });
            t.setRepeats(false);
            t.start();
        });
        System.out.println("FTBTV_SMOKE main returning");
    }
}
