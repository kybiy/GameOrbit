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
        // Installer steps (scripts/new-installer-resources.ps1): headless, before JavaFX and the instance lock.
        if (args.length > 0 && InstallerRecovery.COPY_FLAG.equals(args[0])) {
            System.exit(InstallerRecovery.runCopy(Arrays.asList(args)));
        }
        if (args.length > 0 && InstallerRecovery.FINISH_FLAG.equals(args[0])) {
            System.exit(InstallerRecovery.runFinishUpgrade(Arrays.asList(args)));
        }
        Application.launch(GameOrbitApp.class, args);
    }
}
