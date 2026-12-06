package horserace;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.IOException;
import java.util.Locale;

public final class HorseRaceController implements RaceClient.Listener {

    private static final int HORSE_COUNT = 6;
    private static final int FINISH_POS = 100;
    private static final double HORSE_HALF_WIDTH = 22.0; // Matches prefWidth="44" in horse_race.fxml

    private Stage winnerPopupStage;
    private long popupShownForRound = -1;

    @FXML private TextField hostField;
    @FXML private TextField portField;
    @FXML private Button connectButton;
    @FXML private Label connectionStatusLabel;
    @FXML private Label clientIdLabel;

    @FXML private Label roundLabel;
    @FXML private Label phaseLabel;
    @FXML private Label countdownLabel;
    @FXML private Label mySelectionLabel;

    @FXML private Button selectBtn1, selectBtn2, selectBtn3, selectBtn4, selectBtn5, selectBtn6;
    @FXML private Pane trackPane1, trackPane2, trackPane3, trackPane4, trackPane5, trackPane6;
    @FXML private Line finishLine1, finishLine2, finishLine3, finishLine4, finishLine5, finishLine6;
    @FXML private StackPane horseToken1, horseToken2, horseToken3, horseToken4, horseToken5, horseToken6;
    @FXML private Label posLabel1, posLabel2, posLabel3, posLabel4, posLabel5, posLabel6;
    @FXML private Label ownerLabel1, ownerLabel2, ownerLabel3, ownerLabel4, ownerLabel5, ownerLabel6;

    @FXML private Button watchOnlyButton;
    @FXML private Button startRaceButton;
    @FXML private Button newRaceButton;
    @FXML private Label resultBannerLabel;
    @FXML private Label feedbackLabel;

    private Button[] selectButtons;
    private Pane[] trackPanes;
    private Line[] finishLines;
    private StackPane[] horseTokens;
    private Label[] posLabels;
    private Label[] ownerLabels;

    private RaceClientModel model;
    private RaceClient client;
    private Timeline countdownTicker;

    @FXML
    public void initialize() {
        selectButtons = new Button[]{selectBtn1, selectBtn2, selectBtn3, selectBtn4, selectBtn5, selectBtn6};
        trackPanes = new Pane[]{trackPane1, trackPane2, trackPane3, trackPane4, trackPane5, trackPane6};
        finishLines = new Line[]{finishLine1, finishLine2, finishLine3, finishLine4, finishLine5, finishLine6};
        horseTokens = new StackPane[]{horseToken1, horseToken2, horseToken3, horseToken4, horseToken5, horseToken6};
        posLabels = new Label[]{posLabel1, posLabel2, posLabel3, posLabel4, posLabel5, posLabel6};
        ownerLabels = new Label[]{ownerLabel1, ownerLabel2, ownerLabel3, ownerLabel4, ownerLabel5, ownerLabel6};

        for (int i = 0; i < HORSE_COUNT; i++) {
            final int index = i;
            finishLines[i].getStrokeDashArray().addAll(5.0, 4.0);
            trackPanes[i].widthProperty().addListener((obs, oldW, newW) -> layoutHorseToken(index));
        }

        countdownTicker = new Timeline(new KeyFrame(Duration.millis(100), e -> refreshCountdownLabel()));
        countdownTicker.setCycleCount(Animation.INDEFINITE);
        countdownTicker.play();
    }

    public void initSession(RaceClientModel model, RaceClient client, String initialHost, String initialPort) {
        this.model = model;
        this.client = client;
        hostField.setText(initialHost);
        portField.setText(initialPort);
        refreshControls();
        attemptConnect();
    }

    public void shutdown() {
        closeWinnerPopup();
        if (countdownTicker != null) {
            countdownTicker.stop();
        }
        if (client != null) {
            client.close();
        }
    }

    @FXML
    private void handleReconnect() {
        attemptConnect();
    }

    @FXML private void handleSelectHorse1() { sendSelect(1); }
    @FXML private void handleSelectHorse2() { sendSelect(2); }
    @FXML private void handleSelectHorse3() { sendSelect(3); }
    @FXML private void handleSelectHorse4() { sendSelect(4); }
    @FXML private void handleSelectHorse5() { sendSelect(5); }
    @FXML private void handleSelectHorse6() { sendSelect(6); }

    private void sendSelect(int horseNumber) {
        RaceSnapshot s = model.getSnapshot();
        if (s != null) {
            client.sendSelect(s.roundId(), horseNumber);
        }
    }

    @FXML
    private void handleWatchOnly() {
        RaceSnapshot s = model.getSnapshot();
        if (s != null) {
            client.sendWatch(s.roundId());
        }
    }

    @FXML
    private void handleStartRace() {
        RaceSnapshot s = model.getSnapshot();
        if (s != null) {
            client.sendStart(s.roundId());
        }
    }

    @FXML
    private void handleNewRace() {
        RaceSnapshot s = model.getSnapshot();
        if (s != null) {
            client.sendNewRace(s.roundId());
        }
    }

    private void attemptConnect() {
        String host = hostField.getText().trim();
        if (host.isEmpty()) {
            host = Protocol.DEFAULT_HOST;
            hostField.setText(host);
        }

        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            onFeedback(true, "Invalid port number. Enter a value between 1 and 65535.");
            return;
        }

        closeWinnerPopup();
        popupShownForRound = -1;
        model.setConnected(false);
        connectionStatusLabel.setText("Connecting to " + host + ":" + port + "...");
        connectionStatusLabel.setTextFill(Color.web("#b45309"));
        clientIdLabel.setText("ID: Connecting...");
        refreshControls();

        client.connect(host, port);
    }

    @Override
    public void onConnected(String clientId) {
        model.setConnected(true);
        model.setClientId(clientId);

        connectionStatusLabel.setText("Connected");
        connectionStatusLabel.setTextFill(Color.web("#15803d"));
        clientIdLabel.setText("ID: " + clientId);
        onFeedback(false, "Connected as " + clientId + ".");
        refreshControls();
    }

    @Override
    public void onStateUpdated(RaceSnapshot snapshot) {
        model.setSnapshot(snapshot);

        roundLabel.setText("Round: " + snapshot.roundId());
        phaseLabel.setText("Phase: " + snapshot.phase().name());
        refreshCountdownLabel();

        int[] positions = snapshot.positions();
        String[] owners = snapshot.owners();
        String myId = model.getClientId();

        for (int i = 0; i < HORSE_COUNT; i++) {
            String owner = owners[i] == null ? "" : owners[i];
            boolean isMine = !myId.isEmpty() && myId.equals(owner);
            boolean isWinner = snapshot.winnerHorse() == (i + 1);

            posLabels[i].setText(positions[i] + "%");

            if (owner.isEmpty()) {
                ownerLabels[i].setText("Available");
                ownerLabels[i].setTextFill(Color.web("#16a34a"));
                ownerLabels[i].setFont(Font.font("System", FontWeight.NORMAL, 12));
            } else if (isMine) {
                ownerLabels[i].setText(owner + " (You)");
                ownerLabels[i].setTextFill(Color.web("#2563eb"));
                ownerLabels[i].setFont(Font.font("System", FontWeight.BOLD, 12));
            } else {
                ownerLabels[i].setText(owner);
                ownerLabels[i].setTextFill(Color.web("#475569"));
                ownerLabels[i].setFont(Font.font("System", FontWeight.NORMAL, 12));
            }

            if (isWinner) {
                trackPanes[i].setStyle("-fx-background-color: #dcfce7; -fx-border-color: #16a34a; -fx-border-width: 2; -fx-border-radius: 4; -fx-background-radius: 4;");
            } else if (isMine) {
                trackPanes[i].setStyle("-fx-background-color: #eff6ff; -fx-border-color: #3b82f6; -fx-border-width: 1.5; -fx-border-radius: 4; -fx-background-radius: 4;");
            } else {
                trackPanes[i].setStyle("-fx-background-color: #f8fafc; -fx-border-color: #cbd5e1; -fx-border-radius: 4; -fx-background-radius: 4;");
            }

            layoutHorseToken(i);
        }

        int myHorse = model.getSelectedHorse();
        if (myHorse > 0) {
            mySelectionLabel.setText("Status: Selected Horse " + myHorse);
            mySelectionLabel.setTextFill(Color.web("#4ade80"));
        } else {
            mySelectionLabel.setText("Status: Spectator (Watching)");
            mySelectionLabel.setTextFill(Color.web("#38bdf8"));
        }

        refreshResultBanner(snapshot);

        if (snapshot.phase() == RaceEngine.Phase.FINISHED) {
            if (popupShownForRound != snapshot.roundId()) {
                popupShownForRound = snapshot.roundId();
                showWinnerPopup(snapshot);
            }
        } else {
            closeWinnerPopup();
        }

        refreshControls();
    }

    @Override
    public void onFeedback(boolean isError, String message) {
        boolean looksLikeRejection = isError
                || message.contains("already taken")
                || message.contains("closed")
                || message.contains("older round")
                || message.contains("frozen")
                || message.contains("must be from");

        feedbackLabel.setText((looksLikeRejection ? "Notice: " : "Server: ") + message);
        feedbackLabel.setTextFill(looksLikeRejection ? Color.web("#dc2626") : Color.web("#15803d"));
    }

    @Override
    public void onDisconnected(String reason) {
        closeWinnerPopup();
        model.setConnected(false);
        connectionStatusLabel.setText("Disconnected");
        connectionStatusLabel.setTextFill(Color.web("#dc2626"));
        clientIdLabel.setText("ID: Disconnected");
        onFeedback(true, reason);
        refreshControls();
    }

    private void showWinnerPopup(RaceSnapshot s) {
        closeWinnerPopup();
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/horserace/winner_popup.fxml"));
            Parent popupRoot = loader.load();

            WinnerPopupController popupController = loader.getController();
            popupController.configure(
                    s,
                    model.getClientId(),
                    () -> {
                        RaceSnapshot current = model.getSnapshot();
                        if (current != null) {
                            client.sendNewRace(current.roundId());
                        }
                    },
                    this::closeWinnerPopup
            );

            winnerPopupStage = new Stage();
            winnerPopupStage.initModality(Modality.NONE);
            Window ownerWindow = roundLabel.getScene() != null ? roundLabel.getScene().getWindow() : null;
            if (ownerWindow != null) {
                winnerPopupStage.initOwner(ownerWindow);
            }
            winnerPopupStage.setTitle("Round " + s.roundId() + " Results");
            winnerPopupStage.setResizable(false);
            winnerPopupStage.setScene(new Scene(popupRoot));
            winnerPopupStage.show();
        } catch (IOException e) {
            onFeedback(true, "Could not load winner popup: " + e.getMessage());
        }
    }

    private void closeWinnerPopup() {
        if (winnerPopupStage != null) {
            winnerPopupStage.close();
            winnerPopupStage = null;
        }
    }

    private void refreshCountdownLabel() {
        RaceSnapshot s = model.getSnapshot();
        if (!model.isConnected() || s == null || s.phase() != RaceEngine.Phase.WAITING) {
            countdownLabel.setText("Countdown: --");
            return;
        }
        if (s.countdownMillis() <= 0) {
            countdownLabel.setText("Countdown: 20.0s");
            return;
        }
        long remaining = model.getInterpolatedCountdownMillis();
        countdownLabel.setText(String.format(Locale.US, "Countdown: %.1fs", remaining / 1000.0));
    }

    private void refreshResultBanner(RaceSnapshot s) {
        switch (s.phase()) {
            case WAITING -> {
                resultBannerLabel.setText("Selection Open: Pick an available horse or press Start Race Now.");
                resultBannerLabel.setStyle("-fx-background-color: #e2e8f0; -fx-background-radius: 6;");
                resultBannerLabel.setTextFill(Color.web("#0f172a"));
            }
            case RUNNING -> {
                resultBannerLabel.setText("Race in progress! Selections are locked.");
                resultBannerLabel.setStyle("-fx-background-color: #fef3c7; -fx-background-radius: 6;");
                resultBannerLabel.setTextFill(Color.web("#92400e"));
            }
            case FINISHED -> {
                double seconds = s.elapsedMillis() / 1000.0;
                String line1 = "Horse " + s.winnerHorse() + " wins!";
                String line2 = s.winnerClient().isEmpty()
                        ? "No client wins because nobody selected Horse " + s.winnerHorse() + "."
                        : s.winnerClient() + " wins because they selected Horse " + s.winnerHorse() + ".";
                String line3 = String.format(Locale.US, "Race time: %.2f seconds", seconds);

                resultBannerLabel.setText(line1 + "\n" + line2 + "\n" + line3);
                resultBannerLabel.setStyle("-fx-background-color: #dcfce7; -fx-background-radius: 6; -fx-border-color: #16a34a; -fx-border-radius: 6;");
                resultBannerLabel.setTextFill(Color.web("#14532d"));
            }
        }
    }

    private void refreshControls() {
        RaceSnapshot s = model.getSnapshot();
        boolean hasState = model.isConnected() && s != null;
        boolean isWaiting = hasState && s.phase() == RaceEngine.Phase.WAITING;
        boolean isFinished = hasState && s.phase() == RaceEngine.Phase.FINISHED;

        String[] owners = hasState ? s.owners() : new String[HORSE_COUNT];
        String myId = model.getClientId();
        boolean ownsAnyHorse = model.getSelectedHorse() > 0;

        for (int i = 0; i < HORSE_COUNT; i++) {
            String owner = owners[i] == null ? "" : owners[i];
            boolean isMine = !myId.isEmpty() && myId.equals(owner);
            boolean takenByOther = !owner.isEmpty() && !isMine;

            selectButtons[i].setDisable(!isWaiting || isMine || takenByOther);
            selectButtons[i].setText(isMine ? "Selected" : "Select");
        }

        watchOnlyButton.setDisable(!isWaiting || !ownsAnyHorse);
        startRaceButton.setDisable(!isWaiting);
        newRaceButton.setDisable(!isFinished);
    }

    private void layoutHorseToken(int index) {
        Pane trackPane = trackPanes[index];
        Line finishLine = finishLines[index];
        StackPane horseToken = horseTokens[index];

        double width = trackPane.getWidth();
        if (width <= 0) {
            width = 450;
        }
        double startX = 24;
        double finishX = Math.max(startX + 60, width - 24);
        finishLine.setStartX(finishX);
        finishLine.setEndX(finishX);

        RaceSnapshot s = model.getSnapshot();
        int pos = (s != null) ? Math.max(0, Math.min(FINISH_POS, s.positions()[index])) : 0;

        double usableTravel = (finishX - startX) - HORSE_HALF_WIDTH;
        double ratio = pos / (double) FINISH_POS;
        double centerX = startX + (usableTravel * ratio);
        horseToken.setLayoutX(Math.max(4, centerX - HORSE_HALF_WIDTH));
    }
}