package com.photonest.ui;

import java.util.Arrays;
import java.util.List;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

/** Original Photonest mark: a sun over two layered hills on a deep blue tile. */
public final class AppLogo {

    /** The mark is drawn on a 64 x 64 grid and scaled to the requested size. */
    private static final double GRID = 64.0;
    private static final int[] WINDOW_ICON_SIZES = {16, 32, 48, 64, 128};

    private AppLogo() {}

    public static Node create(double size) {
        StackPane holder = new StackPane(mark(size));
        holder.setMinSize(size, size);
        holder.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        holder.setMouseTransparent(true);
        return holder;
    }

    /** Must be called on the JavaFX Application Thread. */
    public static List<Image> windowIcons() {
        return Arrays.stream(WINDOW_ICON_SIZES).mapToObj(AppLogo::render).toList();
    }

    private static Image render(int size) {
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(Color.TRANSPARENT);
        return mark(size).snapshot(parameters, new WritableImage(size, size));
    }

    private static Group mark(double size) {
        Rectangle tile = new Rectangle(GRID, GRID, Color.web("#1d4260"));
        tile.setArcWidth(28);
        tile.setArcHeight(28);

        Circle sun = new Circle(43, 21, 8, Color.web("#ffc04d"));

        SVGPath back = new SVGPath();
        back.setContent("M0 42 L20 24 L42 46 L64 34 L64 64 L0 64 Z");
        back.setFill(Color.web("#f2702f"));
        SVGPath front = new SVGPath();
        front.setContent("M0 54 L16 42 L34 56 L50 44 L64 54 L64 64 L0 64 Z");
        front.setFill(Color.web("#fff1e0"));
        Group hills = new Group(back, front);
        Rectangle clip = new Rectangle(GRID, GRID);
        clip.setArcWidth(28);
        clip.setArcHeight(28);
        hills.setClip(clip);

        Group mark = new Group(tile, sun, hills);
        double scale = size / GRID;
        mark.getTransforms().add(new Scale(scale, scale));
        return new Group(mark);
    }
}
