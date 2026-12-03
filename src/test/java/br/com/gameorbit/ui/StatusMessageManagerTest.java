package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import javafx.scene.Node;
import javafx.util.Duration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class StatusMessageManagerTest {
    private static final class FakeScheduler implements StatusMessageManager.Scheduler {
        private record ScheduledTask(long runAtMs, Runnable action, boolean[] cancelled) {}

        long nowMs;
        final List<ScheduledTask> tasks = new ArrayList<>();

        @Override
        public StatusMessageManager.TimerHandle schedule(Duration delay, Runnable action) {
            long at = nowMs + Math.max(0, Math.round(delay.toMillis()));
            boolean[] cancelled = {false};
            tasks.add(new ScheduledTask(at, action, cancelled));
            return () -> cancelled[0] = true;
        }

        @Override
        public void animateFadeIn(Node node, Duration duration, Runnable onDone) {
            if (onDone != null) onDone.run();
        }

        @Override
        public void animateFadeOut(Node node, Duration duration, Runnable onDone) {
            if (onDone != null) onDone.run();
        }

        void advance(Duration d) {
            nowMs += Math.round(d.toMillis());
            while (true) {
                ScheduledTask due = null;
                for (ScheduledTask t : tasks) {
                    if (!t.cancelled[0] && t.runAtMs <= nowMs) {
                        due = t;
                        break;
                    }
                }
                if (due == null) break;
                tasks.remove(due);
                due.action.run();
            }
        }
    }

    private static StatusMessageManager newManager(LocalizationService i18n, FakeScheduler scheduler) {
        return new StatusMessageManager(
                i18n,
                () -> false,
                scheduler,
                Duration.seconds(10),
                Duration.seconds(4),
                Duration.seconds(4),
                Duration.seconds(5),
                Duration.seconds(6),
                Duration.millis(250),
                false
        );
    }

    @Test
    void successfulLaunchConfirmsViaPlaytimeAndAutoDismissesAfterFourSeconds() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game castle = new Game("steam:204360", "Castle Crashers", "Steam", "", "", "steam://rungameid/204360", true, "", 0, false);
        mgr.beginLaunch(castle);
        assertEquals(StatusMessageManager.Type.LOADING, mgr.currentType());
        assertEquals("Iniciando Castle Crashers...", mgr.currentText());

        mgr.onMonitorTick(Set.of("steam:204360"), Set.of());
        assertEquals(StatusMessageManager.Type.SUCCESS, mgr.currentType());
        assertEquals("Castle Crashers aberto com sucesso!", mgr.currentText());
        assertEquals(0, mgr.pendingLaunchCount());

        scheduler.advance(Duration.seconds(3.5));
        assertTrue(mgr.isVisible());

        scheduler.advance(Duration.seconds(1));
        assertFalse(mgr.isVisible());
        assertEquals("", mgr.currentText());
    }

    @Test
    void failedLaunchCancelsPendingAndShowsError() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.EN_US);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game game = new Game("local:1", "Broken", "Local", "", "X:/missing.exe", "", true, "", 0, false);
        mgr.beginLaunch(game);
        mgr.failLaunch(game.id(), () -> i18n.t("status.error", "Executable not found"));

        assertEquals(StatusMessageManager.Type.ERROR, mgr.currentType());
        assertTrue(mgr.currentText().contains("Executable not found"));
        assertEquals(0, mgr.pendingLaunchCount());

        scheduler.advance(Duration.seconds(7));
        assertFalse(mgr.isVisible());
    }

    @Test
    void delayedLaunchTimesOutToWaitingMessageAndDisappearsAutomatically() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game cyberpunk = new Game("steam:1091500", "Cyberpunk 2077", "Steam", "", "", "steam://rungameid/1091500", true, "", 0, false);
        mgr.beginLaunch(cyberpunk);
        assertEquals(StatusMessageManager.Type.LOADING, mgr.currentType());

        scheduler.advance(Duration.seconds(10));
        assertEquals(StatusMessageManager.Type.INFO, mgr.currentType());
        assertEquals("Inicialização solicitada. Aguardando confirmação do jogo.", mgr.currentText());
        assertEquals(0, mgr.pendingLaunchCount());

        scheduler.advance(Duration.seconds(5));
        assertFalse(mgr.isVisible());
    }

    @Test
    void launcherOnlyClientShowsSpecificMessageForRiotAndLoadingBay() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game lol = new Game("riot:league_of_legends", "League of Legends", "Riot Games", "", "", "", true, "", 0, false);
        mgr.beginLaunch(lol);
        mgr.onMonitorTick(Set.of(), Set.of("Riot Games"));

        assertEquals(StatusMessageManager.Type.SUCCESS, mgr.currentType());
        assertEquals("Riot Client aberto. Clique em Jogar para iniciar o League of Legends.", mgr.currentText());

        i18n.setPreference(LanguagePreference.EN_US);
        mgr.refreshLanguage();
        assertEquals("Riot Client opened. Click Play to launch League of Legends.", mgr.currentText());

        Game other = new Game("loadingbay:once_human", "Once Human", "Loading Bay", "", "", "", true, "", 0, false);
        mgr.beginLaunch(other);
        mgr.onMonitorTick(Set.of(), Set.of("Loading Bay"));
        assertEquals("Once Human client opened successfully.", mgr.currentText());

        scheduler.advance(Duration.seconds(5));
        assertFalse(mgr.isVisible());
    }

    @Test
    void marvelRivalsPartialLaunchGuidesTheManualStepsAndSucceedsOnlyWithTheGame() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game rivals = new Game("loadingbay:31", "Marvel Rivals", "Loading Bay", "", "", "", true, "", 0, false);
        mgr.beginLaunch(rivals);
        assertEquals(StatusMessageManager.Type.LOADING, mgr.currentType());
        assertEquals("Abrindo Marvel Rivals pelo Loading Bay. Aprove o aviso de administrador do Windows e clique em LANÇAR no launcher do Marvel Rivals.",
                mgr.currentText());

        // Loading Bay running is not success: the UAC prompt and the game's launcher are still manual.
        mgr.onMonitorTick(Set.of(), Set.of("Loading Bay"));
        assertEquals(StatusMessageManager.Type.LOADING, mgr.currentType());
        assertEquals(1, mgr.pendingLaunchCount());

        // Longer than the normal launch timeout: the user is still approving UAC / clicking Launch.
        scheduler.advance(Duration.seconds(90));
        assertEquals(1, mgr.pendingLaunchCount());
        i18n.setPreference(LanguagePreference.EN_US);
        mgr.refreshLanguage();
        assertEquals("Opening Marvel Rivals through Loading Bay. Approve the Windows administrator prompt, then click Launch in the Marvel Rivals launcher.",
                mgr.currentText());

        mgr.onMonitorTick(Set.of("loadingbay:31"), Set.of("Loading Bay"));
        assertEquals(StatusMessageManager.Type.SUCCESS, mgr.currentType());
        assertEquals("Marvel Rivals launched successfully!", mgr.currentText());
        assertEquals(0, mgr.pendingLaunchCount());

        // Nobody clicked Launch: after the extended wait, the usual "waiting for confirmation" info.
        i18n.setPreference(LanguagePreference.PT_BR);
        mgr.beginLaunch(rivals);
        scheduler.advance(StatusMessageManager.MANUAL_FINAL_STEP_TIMEOUT);
        assertEquals(StatusMessageManager.Type.INFO, mgr.currentType());
        assertEquals("Inicialização solicitada. Aguardando confirmação do jogo.", mgr.currentText());
        assertEquals(0, mgr.pendingLaunchCount());
    }

    @Test
    void consecutiveMessagesCancelOlderTimersAndSwitchLanguageCleanly() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game first = new Game("steam:1", "First Game", "Steam", "", "", "", true, "", 0, false);
        mgr.beginLaunch(first);
        mgr.onMonitorTick(Set.of("steam:1"), Set.of());
        assertEquals("First Game aberto com sucesso!", mgr.currentText());

        scheduler.advance(Duration.seconds(2));
        mgr.showSuccess(() -> i18n.t("launcher.status.opened", "Second Game"));
        assertEquals("Second Game aberto com sucesso!", mgr.currentText());

        // Advancing 2.5s would have expired First Game's 4s timer, but must NOT clear Second Game!
        scheduler.advance(Duration.seconds(2.5));
        assertTrue(mgr.isVisible());
        assertEquals("Second Game aberto com sucesso!", mgr.currentText());

        i18n.setPreference(LanguagePreference.EN_US);
        mgr.refreshLanguage();
        assertEquals("Second Game launched successfully!", mgr.currentText());

        scheduler.advance(Duration.seconds(2));
        assertFalse(mgr.isVisible());
    }

    @Test
    void simultaneousLaunchesConfirmIndependently() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.EN_US);
        FakeScheduler scheduler = new FakeScheduler();
        StatusMessageManager mgr = newManager(i18n, scheduler);

        Game g1 = new Game("steam:1", "Game One", "Steam", "", "", "", true, "", 0, false);
        Game g2 = new Game("steam:2", "Game Two", "Steam", "", "", "", true, "", 0, false);
        mgr.beginLaunch(g1);
        mgr.beginLaunch(g2);
        assertEquals(2, mgr.pendingLaunchCount());
        assertEquals("Launching Game Two...", mgr.currentText());

        mgr.onMonitorTick(Set.of("steam:1"), Set.of());
        assertEquals(1, mgr.pendingLaunchCount());
        assertEquals("Game One launched successfully!", mgr.currentText());

        mgr.onMonitorTick(Set.of("steam:1", "steam:2"), Set.of());
        assertEquals(0, mgr.pendingLaunchCount());
        assertEquals("Game Two launched successfully!", mgr.currentText());
    }
}
