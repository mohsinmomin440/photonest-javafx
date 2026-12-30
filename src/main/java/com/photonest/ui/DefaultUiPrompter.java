package com.photonest.ui;

import com.photonest.core.Guide;
import com.photonest.core.TextSpec;
import com.photonest.filter.adjust.CurvesParams;
import com.photonest.filter.adjust.LevelsParams;
import com.photonest.io.AutosaveService;
import com.photonest.io.ImageExporter;
import com.photonest.ui.EditorActions.UiPrompter;
import com.photonest.ui.EditorActions.UnsavedDecision;
import com.photonest.ui.dialog.AddGuideDialog;
import com.photonest.ui.dialog.CanvasSizeDialog;
import com.photonest.ui.dialog.CurvesDialog;
import com.photonest.ui.dialog.ExportDialog;
import com.photonest.ui.dialog.FillDialog;
import com.photonest.ui.dialog.FilterDialog;
import com.photonest.ui.dialog.ImageSizeDialog;
import com.photonest.ui.dialog.LevelsDialog;
import com.photonest.ui.dialog.NewDocumentDialog;
import com.photonest.ui.dialog.SelectionModifyDialog;
import com.photonest.ui.dialog.ShortcutsDialog;
import com.photonest.ui.dialog.TextDialog;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Standard JavaFX dialog, alert, and native file chooser implementation of {@link UiPrompter}.
 */
final class DefaultUiPrompter implements UiPrompter {

    @Override
    public Optional<NewDocumentDialog.Result> promptNewDocument(Window owner) {
        return new NewDocumentDialog(owner).showAndWait();
    }

    @Override
    public List<Path> chooseOpenImages(Window owner, Path initialDirectory, boolean allowMultiple) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(allowMultiple ? "Open Image or Project" : "Open Image as Layer");
        if (allowMultiple) {
            chooser.getExtensionFilters().addAll(
                    new FileChooser.ExtensionFilter(
                            "Supported Files (*.png, *.jpg, *.jpeg, *.bmp, *.gif, *.pnest)",
                            "*.png",
                            "*.jpg",
                            "*.jpeg",
                            "*.bmp",
                            "*.gif",
                            "*.pnest"),
                    new FileChooser.ExtensionFilter("Photonest Project (*.pnest)", "*.pnest"),
                    new FileChooser.ExtensionFilter("PNG (*.png)", "*.png"),
                    new FileChooser.ExtensionFilter("JPEG (*.jpg, *.jpeg)", "*.jpg", "*.jpeg"),
                    new FileChooser.ExtensionFilter("BMP (*.bmp)", "*.bmp"),
                    new FileChooser.ExtensionFilter("GIF (*.gif)", "*.gif"));
        } else {
            chooser.getExtensionFilters().addAll(
                    new FileChooser.ExtensionFilter(
                            "Supported Images (*.png, *.jpg, *.jpeg, *.bmp, *.gif)",
                            "*.png",
                            "*.jpg",
                            "*.jpeg",
                            "*.bmp",
                            "*.gif"),
                    new FileChooser.ExtensionFilter("PNG (*.png)", "*.png"),
                    new FileChooser.ExtensionFilter("JPEG (*.jpg, *.jpeg)", "*.jpg", "*.jpeg"),
                    new FileChooser.ExtensionFilter("BMP (*.bmp)", "*.bmp"),
                    new FileChooser.ExtensionFilter("GIF (*.gif)", "*.gif"));
        }
        if (initialDirectory != null && Files.isDirectory(initialDirectory)) {
            chooser.setInitialDirectory(initialDirectory.toFile());
        }
        if (allowMultiple) {
            List<File> files = chooser.showOpenMultipleDialog(owner);
            return files == null ? List.of() : files.stream().map(File::toPath).toList();
        }
        File single = chooser.showOpenDialog(owner);
        return single == null ? List.of() : List.of(single.toPath());
    }

    @Override
    public Optional<ExportDialog.Result> promptExport(
            Window owner,
            String defaultBaseName,
            Path initialDirectory,
            Path preselectedFile,
            ImageExporter.Format initialFormat,
            boolean saveNoticeVisible) {
        ExportDialog dialog = new ExportDialog(
                owner, defaultBaseName, initialDirectory, preselectedFile, initialFormat, saveNoticeVisible);
        return dialog.showAndWait();
    }

    @Override
    public UnsavedDecision promptUnsavedChanges(Window owner, String documentTitle) {
        Alert alert = new Alert(AlertType.CONFIRMATION);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle("Unsaved Changes");
        alert.setHeaderText("Save changes to \"" + documentTitle + "\" before closing?");
        alert.setContentText("Your changes will be lost if you don't save them.");

        ButtonType saveBtn = new ButtonType("Save", ButtonData.YES);
        ButtonType dontSaveBtn = new ButtonType("Don't Save", ButtonData.NO);
        ButtonType cancelBtn = new ButtonType("Cancel", ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(saveBtn, dontSaveBtn, cancelBtn);

        Optional<ButtonType> result = alert.showAndWait();
        if (result.isEmpty() || result.get() == cancelBtn) {
            return UnsavedDecision.CANCEL;
        }
        return result.get() == saveBtn ? UnsavedDecision.SAVE : UnsavedDecision.DONT_SAVE;
    }

    @Override
    public void showError(Window owner, String title, String header, String message) {
        Alert alert = new Alert(AlertType.ERROR);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle(title);
        alert.setHeaderText(header);
        alert.setContentText(message);
        alert.showAndWait();
    }

    @Override
    public void showAbout(Window owner) {
        Alert alert = new Alert(AlertType.INFORMATION);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle("About Photonest");
        alert.setHeaderText("Photonest 0.1.0");
        alert.setContentText(
                "Desktop layered image editor built with Java "
                        + System.getProperty("java.version")
                        + " and JavaFX "
                        + System.getProperty("javafx.version", "21")
                        + ".");
        alert.showAndWait();
    }

    @Override
    public Optional<ImageSizeDialog.Result> promptImageSize(
            Window owner, int currentWidth, int currentHeight) {
        return new ImageSizeDialog(owner, currentWidth, currentHeight).showAndWait();
    }

    @Override
    public Optional<CanvasSizeDialog.Result> promptCanvasSize(
            Window owner,
            int currentWidth,
            int currentHeight,
            int foregroundArgb,
            int backgroundArgb) {
        return new CanvasSizeDialog(
                        owner, currentWidth, currentHeight, foregroundArgb, backgroundArgb)
                .showAndWait();
    }

    @Override
    public Optional<Double> promptSelectionModify(Window owner, SelectionModifyDialog.Mode mode) {
        return new SelectionModifyDialog(owner, mode).showAndWait();
    }

    @Override
    public Optional<FillDialog.Result> promptFill(
            Window owner, int foregroundArgb, int backgroundArgb) {
        return new FillDialog(owner, foregroundArgb, backgroundArgb).showAndWait();
    }

    @Override
    public boolean supportsProjectSave() {
        return true;
    }

    @Override
    public Optional<Path> promptSaveProject(
            Window owner, String defaultBaseName, Path initialDirectory) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Photonest Project");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Photonest Project (*.pnest)", "*.pnest"));
        String base = (defaultBaseName == null || defaultBaseName.isBlank()) ? "Untitled" : defaultBaseName;
        chooser.setInitialFileName(base + ".pnest");
        if (initialDirectory != null && Files.isDirectory(initialDirectory)) {
            chooser.setInitialDirectory(initialDirectory.toFile());
        }
        File chosen = chooser.showSaveDialog(owner);
        if (chosen == null) {
            return Optional.empty();
        }
        Path path = chosen.toPath();
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pnest")) {
            path = path.resolveSibling(path.getFileName() + ".pnest");
        }
        return Optional.of(path);
    }

    @Override
    public boolean promptRecovery(Window owner, List<AutosaveService.RecoveryEntry> entries) {
        Alert alert = new Alert(AlertType.CONFIRMATION);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle("Recover Unsaved Work");
        alert.setHeaderText("Photonest found " + entries.size() + " unsaved document(s) from a previous session.");
        StringBuilder names = new StringBuilder();
        for (AutosaveService.RecoveryEntry entry : entries) {
            if (!names.isEmpty()) {
                names.append("\n");
            }
            names.append("• ").append(entry.title());
        }
        alert.setContentText("Do you want to recover them?\n\n" + names);

        ButtonType recoverBtn = new ButtonType("Recover", ButtonData.YES);
        ButtonType discardBtn = new ButtonType("Discard", ButtonData.NO);
        alert.getButtonTypes().setAll(recoverBtn, discardBtn);
        Optional<ButtonType> result = alert.showAndWait();
        return result.isPresent() && result.get() == recoverBtn;
    }

    @Override
    public Optional<TextSpec> promptText(Window owner, TextSpec initial) {
        return new TextDialog(owner, initial).showAndWait();
    }

    @Override
    public Optional<Guide> promptAddGuide(Window owner, int docWidth, int docHeight) {
        return new AddGuideDialog(owner, docWidth, docHeight).showAndWait();
    }

    @Override
    public void showShortcuts(Window owner) {
        new ShortcutsDialog(owner).showAndWait();
    }

    @Override
    public <P> Optional<P> promptFilter(Window owner, FilterPreviewSession<P> session) {
        return switch (session.entry().uiKind()) {
            case IMMEDIATE -> Optional.of(session.entry().defaults());
            case GENERIC_DIALOG -> new FilterDialog<>(owner, session).showAndWait();
            case LEVELS_DIALOG -> showTypedLevelsDialog(owner, session);
            case CURVES_DIALOG -> showTypedCurvesDialog(owner, session);
        };
    }

    @SuppressWarnings("unchecked")
    private static <P> Optional<P> showTypedLevelsDialog(
            Window owner, FilterPreviewSession<P> session) {
        return (Optional<P>) new LevelsDialog(owner, (FilterPreviewSession<LevelsParams>) session).showAndWait();
    }

    @SuppressWarnings("unchecked")
    private static <P> Optional<P> showTypedCurvesDialog(
            Window owner, FilterPreviewSession<P> session) {
        return (Optional<P>) new CurvesDialog(owner, (FilterPreviewSession<CurvesParams>) session).showAndWait();
    }
}
