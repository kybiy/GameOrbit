package br.com.gameorbit;

import javafx.application.Application;

import java.util.Arrays;

public final class Main {
    private Main() {}
    public static void main(String[] args) {
        // Installer uninstall step: headless, no window, no instance lock, no database access.
        if (args.length > 0 && DirectLaunchUninstall.FLAG.equals(args[0])) {
            System.exit(DirectLaunchUninstall.run(Arrays.asList(args)));
        }
        Application.launch(GameOrbitApp.class, args);
    }
}
