package com.photonest.ui.panel;

import com.photonest.history.Edit;
import com.photonest.history.History;
import com.photonest.session.DocumentSession;
import com.photonest.session.EditorContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Right-hand History panel listing {@code Initial State} (index 0) and every {@link Edit} step
 * in the active {@link DocumentSession}, highlighting the current state, dimming undone states,
 * and jumping to any clicked state via {@link History#jumpTo(int)}.
 */
public final class HistoryPanel extends VBox {

    public static final String INITIAL_STATE_LABEL = "Initial State";

    public record HistoryStep(int index, String label) {}

    private final EditorContext context;
    private final ListView<HistoryStep> stepListView = new ListView<>();
    private final List<Edit> cachedEntries = new ArrayList<>();

    private DocumentSession currentSession;
    private int currentIndex;
    private boolean updatingFromModel;
    private boolean inSelectionJump;
    private boolean disposed;
    private Runnable beforeJump;

    private final Runnable historyListener = this::refreshFromHistory;
    private final ChangeListener<DocumentSession> activeSessionListener =
            (obs, oldSession, newSession) -> bindSession(newSession);

    public HistoryPanel(EditorContext context) {
        this.context = Objects.requireNonNull(context, "context");

        getStyleClass().add("history-panel");
        setMinWidth(240.0);
        setPrefWidth(280.0);

        Label header = new Label("History");
        header.getStyleClass().add("panel-header");
        HBox headerBar = new HBox(header);
        headerBar.getStyleClass().add("panel-header-bar");

        configureListView();
        VBox.setVgrow(stepListView, Priority.ALWAYS);
        getChildren().addAll(headerBar, stepListView);

        context.activeSessionProperty().addListener(activeSessionListener);
        bindSession(context.activeSession());
    }

    public ListView<HistoryStep> stepListView() {
        return stepListView;
    }

    public void setBeforeJump(Runnable beforeJump) {
        this.beforeJump = beforeJump;
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        context.activeSessionProperty().removeListener(activeSessionListener);
        unbindSession();
    }

    private void configureListView() {
        stepListView.getStyleClass().add("history-list");
        stepListView.setPlaceholder(new Label("No document open"));
        stepListView.setAccessibleText("Document History");
        stepListView.setTooltip(new Tooltip("Click any state to jump to it"));
        stepListView.setCellFactory(lv -> new HistoryCell());

        stepListView.getSelectionModel().selectedItemProperty().addListener((obs, oldStep, selected) -> {
            if (updatingFromModel || currentSession == null || selected == null) {
                return;
            }
            History history = currentSession.history();
            if (selected.index() != history.currentIndex()) {
                jumpToStep(history, selected.index());
            }
        });
    }

    private void bindSession(DocumentSession newSession) {
        unbindSession();
        currentSession = newSession;
        if (newSession != null) {
            newSession.history().addListener(historyListener);
        }
        refreshFromHistory();
    }

    private void unbindSession() {
        if (currentSession != null) {
            currentSession.history().removeListener(historyListener);
            currentSession = null;
        }
        cachedEntries.clear();
    }

    private void refreshFromHistory() {
        if (disposed) {
            return;
        }
        updatingFromModel = true;
        try {
            if (currentSession == null) {
                cachedEntries.clear();
                currentIndex = 0;
                stepListView.getItems().clear();
                stepListView.setDisable(true);
                return;
            }
            stepListView.setDisable(false);

            History history = currentSession.history();
            List<Edit> entries = history.entries();
            currentIndex = history.currentIndex();

            if (stepListView.getItems().isEmpty() || !entriesMatchCache(entries)) {
                cachedEntries.clear();
                cachedEntries.addAll(entries);
                List<HistoryStep> steps = new ArrayList<>(entries.size() + 1);
                steps.add(new HistoryStep(0, INITIAL_STATE_LABEL));
                for (int i = 0; i < entries.size(); i++) {
                    steps.add(new HistoryStep(i + 1, entries.get(i).label()));
                }
                stepListView.getItems().setAll(steps);
            }

            if (!inSelectionJump && currentIndex >= 0 && currentIndex < stepListView.getItems().size()) {
                stepListView.getSelectionModel().select(currentIndex);
                stepListView.scrollTo(currentIndex);
            }
            stepListView.refresh();
        } finally {
            updatingFromModel = false;
        }
    }

    private void jumpToStep(History history, int targetIndex) {
        if (beforeJump != null) {
            beforeJump.run();
        }
        inSelectionJump = true;
        try {
            history.jumpTo(targetIndex);
            context.setStatusMessage("");
        } finally {
            inSelectionJump = false;
        }
    }

    private boolean entriesMatchCache(List<Edit> entries) {
        if (cachedEntries.size() != entries.size()) {
            return false;
        }
        for (int i = 0; i < entries.size(); i++) {
            if (cachedEntries.get(i) != entries.get(i)) {
                return false;
            }
        }
        return true;
    }

    private final class HistoryCell extends ListCell<HistoryStep> {

        private final Label indexBadge = new Label();
        private final Label titleLabel = new Label();
        private final HBox row = new HBox(8, indexBadge, titleLabel);

        HistoryCell() {
            getStyleClass().add("history-cell");
            indexBadge.getStyleClass().add("history-step-index");
            indexBadge.setMinWidth(Region.USE_PREF_SIZE);
            titleLabel.getStyleClass().add("history-step-label");
            HBox.setHgrow(titleLabel, Priority.ALWAYS);
            row.setAlignment(Pos.CENTER_LEFT);
            setOnMouseClicked(event -> {
                HistoryStep item = getItem();
                if (item != null && currentSession != null && !isEmpty()) {
                    History history = currentSession.history();
                    if (item.index() != history.currentIndex()) {
                        jumpToStep(history, item.index());
                    }
                }
            });
        }

        @Override
        protected void updateItem(HistoryStep item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().removeAll("history-step-current", "history-step-undone");
            if (empty || item == null) {
                setText(null);
                setGraphic(null);
                setTooltip(null);
                return;
            }
            indexBadge.setText(Integer.toString(item.index()));
            titleLabel.setText(item.label());
            if (item.index() == currentIndex) {
                getStyleClass().add("history-step-current");
            } else if (item.index() > currentIndex) {
                getStyleClass().add("history-step-undone");
            }
            setTooltip(new Tooltip("Jump to: " + item.label()));
            setText(null);
            setGraphic(row);
        }
    }
}
