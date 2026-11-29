package br.com.gameshelf;

import br.com.gameshelf.service.i18n.LocalizationService;
import br.com.gameshelf.ui.TrayPopupMenu;
import javafx.application.Platform;

import javax.swing.SwingUtilities;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;

final class DesktopTray {
    private TrayIcon tray;
    private TrayPopupMenu popupMenu;

    static BufferedImage logo() {
        return logo(48);
    }

    static BufferedImage logo(int size) {
        var im = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        double s = size / 48.0;
        g.scale(s, s);

        // Dark indigo rounded badge matching GameOrbit palette
        GradientPaint bg = new GradientPaint(0, 0, new Color(36, 41, 74), 48, 48, new Color(20, 22, 40));
        g.setPaint(bg);
        g.fill(new RoundRectangle2D.Double(1, 1, 46, 46, 13, 13));

        // Subtle orbital border glow
        g.setStroke(new BasicStroke(1.2f));
        g.setColor(new Color(146, 156, 255, 85));
        g.draw(new RoundRectangle2D.Double(1.5, 1.5, 45, 45, 12.5, 12.5));

        // Stylized geometric "G"
        g.setStroke(new BasicStroke(4.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(240, 241, 247));
        g.draw(new Arc2D.Double(12.5, 12.5, 23, 23, 38, 282, Arc2D.OPEN));
        g.drawLine(24, 24, 34, 24);
        g.drawLine(34, 24, 34, 31);

        // Tilted orbital ring
        var oldTx = g.getTransform();
        g.rotate(-0.48, 24, 24);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(146, 156, 255, 235));
        g.draw(new Arc2D.Double(4.5, 15.5, 39, 17, -25, 230, Arc2D.OPEN));
        // Orbiting satellite node resting on the bright front arc segment
        g.setColor(new Color(199, 210, 254));
        g.fill(new Ellipse2D.Double(40.2, 22.8, 5.2, 5.2));
        g.setTransform(oldTx);

        g.dispose();
        return im;
    }

    void install(LocalizationService i18n, Runnable open, Runnable exit) {
        if (!SystemTray.isSupported()) return;
        try {
            popupMenu = new TrayPopupMenu(i18n, open, exit);
            tray = new TrayIcon(logo(), i18n.t("app.name"), null);
            tray.setImageAutoSize(true);
            tray.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e)) {
                        int x = e.getXOnScreen();
                        int y = e.getYOnScreen();
                        Platform.runLater(() -> {
                            if (popupMenu != null) popupMenu.showAtMouseOrScreen(x, y);
                        });
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() >= 1) {
                        Platform.runLater(() -> {
                            if (popupMenu != null && popupMenu.isShowing()) {
                                popupMenu.hide();
                            } else {
                                open.run();
                            }
                        });
                    }
                }
            });
            SystemTray.getSystemTray().add(tray);
        } catch (Exception e) {
            tray = null;
        }
    }

    void applyTheme(List<String> stylesheets, boolean light, String accentCss) {
        if (popupMenu != null) {
            popupMenu.applyTheme(stylesheets, light, accentCss);
        }
    }

    void updateTexts(LocalizationService i18n) {
        if (tray != null && i18n != null) {
            tray.setToolTip(i18n.t("app.name"));
        }
        if (popupMenu != null) {
            popupMenu.updateTexts(i18n);
        }
    }

    boolean available() {
        return tray != null;
    }

    void close() {
        if (popupMenu != null) {
            popupMenu.dispose();
            popupMenu = null;
        }
        if (tray != null) {
            SystemTray.getSystemTray().remove(tray);
            tray = null;
        }
    }
}
