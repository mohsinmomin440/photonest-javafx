package com.photonest.ui;

import com.photonest.session.EditorContext;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Centered start card shown inside the neutral canvas surround when no documents are open.
 */
final class EmptyWorkspacePane extends VBox {

    private static final int MAX_EMPTY_RECENT_ITEMS = 6;

    private final EditorContext context;
    private final EditorActions actions;
    private final VBox recentFilesBox = new VBox();
    private final VBox recentFilesList = new VBox();
    private final Button clearRecentButton = new Button("Clear Recent Files");
    private final ListChangeListener<Path> recentFilesListener = change -> rebuildRecentFiles();

    EmptyWorkspacePane(EditorContext context, EditorActions actions) {
        this.context = Objects.requireNonNull(context, "context");
        this.actions = Objects.requireNonNull(actions, "actions");

        getStyleClass().add("empty-state");
        setAlignment(Pos.CENTER);
        setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);

        Label titleLabel = new Label("Photonest");
        titleLabel.getStyleClass().add("empty-title");

        Label subtitleLabel = new Label("Create a blank canvas or open an existing image to start editing");
        subtitleLabel.getStyleClass().add("empty-subtitle");

        Button newButton = new Button("New Document...");
        newButton.getStyleClass().addAll("empty-action-button", "accent");
        newButton.setTooltip(new Tooltip("Create a new document (Ctrl+N)"));
        newButton.setAccessibleText("New Document");
        newButton.setOnAction(e -> actions.newDocument());

        Button openButton = new Button("Open Image...");
        openButton.getStyleClass().add("empty-action-button");
        openButton.setTooltip(new Tooltip("Open PNG, JPG, BMP, or GIF image (Ctrl+O)"));
        openButton.setAccessibleText("Open Image");
        openButton.setOnAction(e -> actions.openImage());

        HBox actionButtons = new HBox(10, newButton, openButton);
        actionButtons.setAlignment(Pos.CENTER);

        Label recentTitle = new Label("Recent Files");
        recentTitle.getStyleClass().add("recent-files-title");
        clearRecentButton.getStyleClass().add("clear-recent-button");
        clearRecentButton.setTooltip(new Tooltip("Clear the recent files list"));
        clearRecentButton.setAccessibleText("Clear Recent Files");
        clearRecentButton.setOnAction(e -> context.clearRecentFiles());
        Region spacer = new Region();
        HBox.setHgrow(spacer, javafx.scene.layout.Priority.ALWAYS);
        HBox recentHeader = new HBox(8, recentTitle, spacer, clearRecentButton);
        recentHeader.setAlignment(Pos.CENTER_LEFT);
        recentFilesList.getStyleClass().add("recent-files-list");
        recentFilesBox.getStyleClass().add("recent-files-box");
        recentFilesBox.getChildren().addAll(recentHeader, recentFilesList);

        Label dropHint = new Label("Drag and drop PNG, JPG, BMP, or GIF images here");
        dropHint.getStyleClass().add("drop-hint");

        getChildren().addAll(AppLogo.create(64), titleLabel, subtitleLabel, actionButtons, recentFilesBox, dropHint);
        context.recentFiles().addListener(recentFilesListener);
        rebuildRecentFiles();
    }

    void dispose() {
        context.recentFiles().removeListener(recentFilesListener);
    }

    private void rebuildRecentFiles() {
        recentFilesList.getChildren().clear();
        List<Path> recent = context.recentFiles();
        boolean hasRecent = !recent.isEmpty();
        clearRecentButton.setDisable(!hasRecent);
        recentFilesBox.setVisible(hasRecent);
        recentFilesBox.setManaged(hasRecent);
        if (!hasRecent) {
            return;
        }

        int count = Math.min(MAX_EMPTY_RECENT_ITEMS, recent.size());
        for (int i = 0; i < count; i++) {
            Path path = recent.get(i);
            String fileName = path.getFileName() != null ? path.getFileName().toString() : path.toString();
            Button itemBtn = new Button(fileName);
            itemBtn.getStyleClass().add("recent-file-button");
            itemBtn.setMaxWidth(Double.MAX_VALUE);
            itemBtn.setAlignment(Pos.CENTER_LEFT);
            itemBtn.setTooltip(new Tooltip(path.toString()));
            itemBtn.setAccessibleText("Open recent file " + fileName);
            itemBtn.setOnAction(e -> actions.openFile(path));
            recentFilesList.getChildren().add(itemBtn);
        }
    }
}
