package br.com.gameorbit.ui;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.PathTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.SequentialTransition;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.ArcTo;
import javafx.scene.shape.Circle;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.transform.Rotate;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Native JavaFX splash screen presenting the GameOrbit emblem where only the
 * orbital satellite glides smoothly along the fixed elliptical ring.
 */
public final class SplashScreen {
    private static final double ORBIT_CX = 64.0;
    private static final double ORBIT_CY = 64.0;
    private static final double ORBIT_RX = 52.0;
    private static final double ORBIT_RY = 21.0;

    // Positioned on the bright front portion of the 52x21 elliptical orbit (#c7d2fe end).
    private static final double END_ANGLE = 0.22;
    private static final double END_X = ORBIT_CX + ORBIT_RX * Math.cos(END_ANGLE);
    private static final double END_Y = ORBIT_CY + ORBIT_RY * Math.sin(END_ANGLE);
    private static final double MID_ANGLE = END_ANGLE + Math.PI;
    private static final double MID_X = ORBIT_CX + ORBIT_RX * Math.cos(MID_ANGLE);
    private static final double MID_Y = ORBIT_CY + ORBIT_RY * Math.sin(MID_ANGLE);

    private static final String INLINE_CSS = """
            .splash-progress {
                -fx-background-color: transparent;
                -fx-padding: 0;
            }
            .splash-progress > .track {
                -fx-background-color: #222735;
                -fx-background-radius: 4;
                -fx-background-insets: 0;
            }
            .splash-progress > .bar {
                -fx-background-color: linear-gradient(to right, #929cff, #c7d2fe);
                -fx-background-radius: 4;
                -fx-background-insets: 0;
            }
            """;

    private final Stage stage;
    private final StackPane outer;
    private final VBox card;
    private final StackPane logoWrap;
    private final Pane logoPane;
    private final SVGPath letterG;
    private final SVGPath backOrbitArc;
    private final SVGPath orbitalArc;
    private final Circle backSatelliteDot;
    private final Circle satelliteDot;
    private final PathTransition orbitTransition;
    private final Label titleLabel;
    private final Label sloganLabel;
    private final ProgressBar progressBar;
    private final SequentialTransition sequence;
    private boolean closing;

    public SplashScreen(Image windowIcon) {
        this(windowIcon, "Your entire gaming universe.");
    }

    /** @param slogan the tagline in the interface language ({@code app.slogan}) */
    public SplashScreen(Image windowIcon, String slogan) {
        boolean transparent = Platform.isSupported(ConditionalFeature.TRANSPARENT_WINDOW);
        this.stage = new Stage(transparent ? StageStyle.TRANSPARENT : StageStyle.UNDECORATED);
        this.stage.setTitle("GameOrbit Splash");
        this.stage.setAlwaysOnTop(true);
        if (windowIcon != null) {
            this.stage.getIcons().add(windowIcon);
        }

        this.letterG = buildLetterG();
        this.backOrbitArc = buildBackArc();
        this.orbitalArc = buildOrbitalArc();

        this.satelliteDot = new Circle(0, 0, 6.5, Color.web("#c7d2fe"));
        this.satelliteDot.setEffect(new DropShadow(8, Color.web("#929cff", 0.75)));
        this.satelliteDot.setTranslateX(END_X);
        this.satelliteDot.setTranslateY(END_Y);

        this.backSatelliteDot = new Circle(0, 0, 6.5, Color.web("#9aa6f8"));
        this.backSatelliteDot.setOpacity(0.88);
        this.backSatelliteDot.setScaleX(0.92);
        this.backSatelliteDot.setScaleY(0.92);
        this.backSatelliteDot.setEffect(new DropShadow(5, Color.web("#7480e8", 0.45)));
        this.backSatelliteDot.translateXProperty().bind(this.satelliteDot.translateXProperty());
        this.backSatelliteDot.translateYProperty().bind(this.satelliteDot.translateYProperty());

        this.satelliteDot.translateXProperty().addListener((obs, o, n) -> updateSatelliteDepth());
        this.satelliteDot.translateYProperty().addListener((obs, o, n) -> updateSatelliteDepth());
        updateSatelliteDepth();

        // Split orbit into explicit back (behind G) and front (in front of G) layers sharing the static tilt.
        Group backOrbitGroup = new Group(backOrbitArc, backSatelliteDot);
        backOrbitGroup.getTransforms().add(new Rotate(-26, ORBIT_CX, ORBIT_CY));

        Group frontOrbitGroup = new Group(orbitalArc, satelliteDot);
        frontOrbitGroup.getTransforms().add(new Rotate(-26, ORBIT_CX, ORBIT_CY));

        Rectangle badge = buildBadge();
        this.logoPane = new Pane(badge, backOrbitGroup, letterG, frontOrbitGroup);
        this.logoPane.setMinSize(128, 128);
        this.logoPane.setPrefSize(128, 128);
        this.logoPane.setMaxSize(128, 128);

        this.logoWrap = new StackPane(logoPane);
        this.logoWrap.setMinSize(128, 128);
        this.logoWrap.setPrefSize(128, 128);
        this.logoWrap.setMaxSize(128, 128);
        this.logoWrap.setOpacity(0);
        this.logoWrap.setScaleX(0.88);
        this.logoWrap.setScaleY(0.88);

        this.titleLabel = new Label("GameOrbit");
        this.titleLabel.setStyle(
                "-fx-font-family: \"Segoe UI\"; -fx-font-size: 28px; -fx-font-weight: bold; -fx-text-fill: #f0f1f7;");
        this.titleLabel.setOpacity(0);
        this.titleLabel.setScaleX(0.96);
        this.titleLabel.setScaleY(0.96);
        VBox.setMargin(this.titleLabel, new Insets(14, 0, 0, 0));

        this.sloganLabel = new Label(slogan == null ? "" : slogan);
        this.sloganLabel.setStyle(
                "-fx-font-family: \"Segoe UI\"; -fx-font-size: 13px; -fx-text-fill: #a6adbf;");
        this.sloganLabel.setOpacity(0);
        this.sloganLabel.setScaleX(0.97);
        this.sloganLabel.setScaleY(0.97);
        VBox.setMargin(this.sloganLabel, new Insets(4, 0, 0, 0));

        this.progressBar = new ProgressBar(0.0);
        this.progressBar.getStyleClass().add("splash-progress");
        this.progressBar.setPrefSize(220, 4);
        this.progressBar.setMinHeight(4);
        this.progressBar.setMaxHeight(4);
        this.progressBar.setOpacity(0);
        VBox.setMargin(this.progressBar, new Insets(20, 0, 0, 0));

        this.card = new VBox(logoWrap, titleLabel, sloganLabel, progressBar);
        this.card.setAlignment(Pos.CENTER);
        this.card.setPrefSize(440, 295);
        this.card.setMinSize(440, 295);
        this.card.setMaxSize(440, 295);
        this.card.setPadding(new Insets(28, 32, 24, 32));
        this.card.setStyle(
                "-fx-background-color: linear-gradient(to bottom right, #181c2e, #10131e);"
                        + " -fx-background-radius: 22;"
                        + " -fx-border-color: rgba(146, 156, 255, 0.28);"
                        + " -fx-border-width: 1;"
                        + " -fx-border-radius: 22;");
        this.card.setEffect(new DropShadow(24, 0, 10, Color.rgb(6, 8, 18, 0.65)));
        this.card.setOpacity(0);

        this.outer = new StackPane(card);
        if (transparent) {
            this.outer.setPadding(new Insets(24));
            this.outer.setStyle("-fx-background-color: transparent;");
        } else {
            this.outer.setPadding(new Insets(0));
            this.outer.setStyle("-fx-background-color: #10131e;");
        }

        Scene scene = new Scene(outer, transparent ? Color.TRANSPARENT : Color.web("#10131e"));
        String encodedCss = URLEncoder.encode(INLINE_CSS, StandardCharsets.UTF_8).replace("+", "%20");
        scene.getStylesheets().add("data:text/css," + encodedCss);
        this.stage.setScene(scene);

        Path orbitPath = new Path(
                new MoveTo(END_X, END_Y),
                new ArcTo(ORBIT_RX, ORBIT_RY, 0, MID_X, MID_Y, false, true),
                new ArcTo(ORBIT_RX, ORBIT_RY, 0, END_X, END_Y, false, true)
        );
        this.orbitTransition = new PathTransition(Duration.millis(1150), orbitPath, satelliteDot);
        this.orbitTransition.setInterpolator(Interpolator.SPLINE(0.22, 1.0, 0.36, 1.0));

        this.sequence = buildAnimationSequence();
    }

    private static Rectangle buildBadge() {
        Rectangle badge = new Rectangle(4, 4, 120, 120);
        badge.setArcWidth(60);
        badge.setArcHeight(60);
        badge.setFill(new LinearGradient(
                0, 0, 1, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#24294a")),
                new Stop(1, Color.web("#141628"))));
        badge.setStroke(Color.web("#929cff", 0.35));
        badge.setStrokeWidth(2.5);
        return badge;
    }

    private static SVGPath buildLetterG() {
        SVGPath g = new SVGPath();
        g.setContent("M87 43 A30 30 0 1 0 92 78 V64 H66");
        g.setFill(Color.TRANSPARENT);
        g.setStroke(Color.web("#f0f1f7"));
        g.setStrokeWidth(11);
        g.setStrokeLineCap(StrokeLineCap.ROUND);
        g.setStrokeLineJoin(StrokeLineJoin.ROUND);
        return g;
    }

    private static SVGPath buildBackArc() {
        SVGPath arc = new SVGPath();
        arc.setContent("M116 64 A52 21 0 0 0 12 64");
        arc.setFill(Color.TRANSPARENT);
        arc.setStroke(Color.web("#6f79d9", 0.55));
        arc.setStrokeWidth(3.6);
        arc.setStrokeLineCap(StrokeLineCap.ROUND);
        return arc;
    }

    private static SVGPath buildOrbitalArc() {
        SVGPath arc = new SVGPath();
        arc.setContent("M12 64 A52 21 0 0 0 116 64");
        arc.setFill(Color.TRANSPARENT);
        arc.setStroke(new LinearGradient(
                0, 0, 1, 0, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#929cff")),
                new Stop(1, Color.web("#c7d2fe"))));
        arc.setStrokeWidth(5.5);
        arc.setStrokeLineCap(StrokeLineCap.ROUND);
        return arc;
    }

    private SequentialTransition buildAnimationSequence() {
        FadeTransition cardFade = new FadeTransition(Duration.millis(360), card);
        cardFade.setFromValue(0);
        cardFade.setToValue(1);
        cardFade.setInterpolator(Interpolator.EASE_OUT);

        FadeTransition logoFade = new FadeTransition(Duration.millis(380), logoWrap);
        logoFade.setFromValue(0);
        logoFade.setToValue(1);
        logoFade.setInterpolator(Interpolator.EASE_OUT);

        ScaleTransition logoScale = new ScaleTransition(Duration.millis(380), logoWrap);
        logoScale.setFromX(0.88);
        logoScale.setFromY(0.88);
        logoScale.setToX(1.0);
        logoScale.setToY(1.0);
        logoScale.setInterpolator(Interpolator.EASE_OUT);

        FadeTransition barFade = new FadeTransition(Duration.millis(380), progressBar);
        barFade.setFromValue(0);
        barFade.setToValue(1);
        barFade.setInterpolator(Interpolator.EASE_OUT);

        ParallelTransition introPhase = new ParallelTransition(cardFade, logoFade, logoScale, barFade);

        FadeTransition titleFade = new FadeTransition(Duration.millis(300), titleLabel);
        titleFade.setFromValue(0);
        titleFade.setToValue(1);
        titleFade.setInterpolator(Interpolator.EASE_OUT);

        ScaleTransition titleScale = new ScaleTransition(Duration.millis(300), titleLabel);
        titleScale.setFromX(0.96);
        titleScale.setFromY(0.96);
        titleScale.setToX(1.0);
        titleScale.setToY(1.0);
        titleScale.setInterpolator(Interpolator.EASE_OUT);

        ParallelTransition titlePhase = new ParallelTransition(titleFade, titleScale);

        PauseTransition beat = new PauseTransition(Duration.millis(80));

        FadeTransition sloganFade = new FadeTransition(Duration.millis(280), sloganLabel);
        sloganFade.setFromValue(0);
        sloganFade.setToValue(1);
        sloganFade.setInterpolator(Interpolator.EASE_OUT);

        ScaleTransition sloganScale = new ScaleTransition(Duration.millis(280), sloganLabel);
        sloganScale.setFromX(0.97);
        sloganScale.setFromY(0.97);
        sloganScale.setToX(1.0);
        sloganScale.setToY(1.0);
        sloganScale.setInterpolator(Interpolator.EASE_OUT);

        ParallelTransition sloganPhase = new ParallelTransition(sloganFade, sloganScale);

        return new SequentialTransition(introPhase, orbitTransition, titlePhase, beat, sloganPhase);
    }

    public void showAndPlay(Runnable onAnimationFinished) {
        stage.show();
        stage.centerOnScreen();
        stage.toFront();
        sequence.setOnFinished(e -> {
            if (onAnimationFinished != null) {
                onAnimationFinished.run();
            }
        });
        sequence.playFromStart();
    }

    public void setProgress(double value) {
        double clamped = Math.clamp(value, 0.0, 1.0);
        if (Platform.isFxApplicationThread()) {
            progressBar.setProgress(clamped);
        } else {
            Platform.runLater(() -> progressBar.setProgress(clamped));
        }
    }

    public void fadeOutAndClose(Runnable onClosed) {
        if (closing) {
            return;
        }
        closing = true;
        FadeTransition fadeOut = new FadeTransition(Duration.millis(240), outer);
        fadeOut.setFromValue(outer.getOpacity());
        fadeOut.setToValue(0);
        fadeOut.setInterpolator(Interpolator.EASE_OUT);
        fadeOut.setOnFinished(e -> {
            stage.close();
            if (onClosed != null) {
                onClosed.run();
            }
        });
        fadeOut.play();
    }

    public void closeImmediately() {
        closing = true;
        sequence.stop();
        stage.close();
    }

    public static boolean isSatelliteInFront(double localX, double localY) {
        return localY >= ORBIT_CY;
    }

    private void updateSatelliteDepth() {
        boolean inFront = isSatelliteInFront(satelliteDot.getTranslateX(), satelliteDot.getTranslateY());
        satelliteDot.setVisible(inFront);
        backSatelliteDot.setVisible(!inFront);
    }

    public Stage stage() {
        return stage;
    }

    public Pane logoPane() {
        return logoPane;
    }

    public SVGPath letterG() {
        return letterG;
    }

    public SVGPath backOrbitArc() {
        return backOrbitArc;
    }

    public SVGPath orbitalArc() {
        return orbitalArc;
    }

    public Circle backSatelliteDot() {
        return backSatelliteDot;
    }

    public Circle satelliteDot() {
        return satelliteDot;
    }

    public PathTransition orbitTransition() {
        return orbitTransition;
    }

    public Label titleLabel() {
        return titleLabel;
    }

    public Label sloganLabel() {
        return sloganLabel;
    }

    public ProgressBar progressBar() {
        return progressBar;
    }

    public Point2D finalSatellitePosition() {
        return new Point2D(END_X, END_Y);
    }
}
