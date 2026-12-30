package com.photonest.ui.dialog;

import com.photonest.ui.FilterPreviewSession;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Window;

/**
 * Shared setup for filter modal dialogs: {@code Apply} / {@code Cancel} buttons, live {@code Preview}
 * toggle, {@code Reset} button, preview resolution hint, and safe original-pixel restoration on cancel.
 */
final class FilterDialogSupport {

    record Controls(
            CheckBox previewCheckBox,
            Button resetButton,
            Button applyButton,
            Button cancelButton,
            HBox footerBar) {}

    private FilterDialogSupport() {}

    static <P> Controls configureDialog(
            Dialog<P> dialog,
            Window owner,
            String title,
            String headerText,
            FilterPreviewSession<P> previewSession,
            Supplier<P> paramsSupplier,
            Consumer<Boolean> onPreviewToggle,
            Runnable onReset) {
        Objects.requireNonNull(dialog, "dialog");
        Objects.requireNonNull(previewSession, "previewSession");
        Objects.requireNonNull(paramsSupplier, "paramsSupplier");
        Objects.requireNonNull(onPreviewToggle, "onPreviewToggle");
        Objects.requireNonNull(onReset, "onReset");

        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle(title);
        dialog.setHeaderText(headerText);
        dialog.setResizable(false);

        dialog.getDialogPane().getStyleClass().addAll("photonest-dialog", "filter-dialog");
        ButtonType applyType = new ButtonType("Apply", ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(applyType, ButtonType.CANCEL);

        Button applyButton = (Button) dialog.getDialogPane().lookupButton(applyType);
        applyButton.setDefaultButton(true);
        applyButton.setTooltip(new Tooltip("Apply " + title + " to the active layer"));
        applyButton.setAccessibleText("Apply");

        Button cancelButton = (Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelButton.setTooltip(new Tooltip("Cancel and restore the original image"));
        cancelButton.setAccessibleText("Cancel");
        cancelButton.addEventHandler(ActionEvent.ACTION, e -> previewSession.cancelAndDispose());

        CheckBox previewCheckBox = new CheckBox("Preview");
        previewCheckBox.setSelected(true);
        previewCheckBox.getStyleClass().add("filter-preview-checkbox");
        previewCheckBox.setTooltip(new Tooltip("Show live preview on the canvas"));
        previewCheckBox.setAccessibleText("Preview");
        previewCheckBox.selectedProperty().addListener((obs, oldVal, enabled) ->
                onPreviewToggle.accept(Boolean.TRUE.equals(enabled)));

        Button resetButton = new Button("Reset");
        resetButton.getStyleClass().add("filter-reset-button");
        resetButton.setTooltip(new Tooltip("Reset all controls to default values"));
        resetButton.setAccessibleText("Reset");
        resetButton.setOnAction(e -> onReset.run());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox footerBar = new HBox(10);
        footerBar.getStyleClass().add("filter-preview-bar");
        footerBar.setAlignment(Pos.CENTER_LEFT);
        footerBar.getChildren().add(previewCheckBox);

        if (previewSession.isDownscaledPreview()) {
            Label badge = new Label("Preview " + previewSession.previewWidth() + "×" + previewSession.previewHeight());
            badge.getStyleClass().add("dialog-hint");
            badge.setTooltip(new Tooltip("Live preview uses a fast downscaled proxy; Apply computes full resolution"));
            footerBar.getChildren().add(badge);
        }
        footerBar.getChildren().addAll(spacer, resetButton);

        dialog.setResultConverter(btn -> btn == applyType ? paramsSupplier.get() : null);
        dialog.setOnHidden(e -> {
            if (dialog.getResult() == null) {
                previewSession.cancelAndDispose();
            }
        });

        return new Controls(previewCheckBox, resetButton, applyButton, cancelButton, footerBar);
    }
}
