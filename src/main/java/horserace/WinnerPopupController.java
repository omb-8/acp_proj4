package horserace;

import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.util.Locale;

public final class WinnerPopupController {

    private static final String[] SILK_HEX = {
            "#e63946", "#0d9488", "#d97706", "#2563eb", "#ea580c", "#7c3aed"
    };

    @FXML private VBox cardRoot;
    @FXML private Label badgeLabel;
    @FXML private Label headlineLabel;
    @FXML private Label outcomeLabel;
    @FXML private Label timeLabel;

    private Runnable onNewRace;
    private Runnable onClose;

    public void configure(RaceSnapshot s, String myClientId, Runnable onNewRace, Runnable onClose) {
        this.onNewRace = onNewRace;
        this.onClose = onClose;

        int horseIdx = Math.max(0, Math.min(5, s.winnerHorse() - 1));
        String silkColor = SILK_HEX[horseIdx];
        double seconds = s.elapsedMillis() / 1000.0;

        cardRoot.setStyle("-fx-background-color: linear-gradient(to bottom, #ffffff, #f8fafc); "
                + "-fx-border-color: " + silkColor + "; -fx-border-width: 3; -fx-border-radius: 10; -fx-background-radius: 10;");
        badgeLabel.setText("HORSE " + s.winnerHorse());
        badgeLabel.setStyle("-fx-background-color: " + silkColor + "; -fx-background-radius: 20;");
        headlineLabel.setText("Horse " + s.winnerHorse() + " wins!");

        boolean iWon = !myClientId.isEmpty() && myClientId.equals(s.winnerClient());
        String outcomeText = s.winnerClient().isEmpty()
                ? "No client wins because nobody selected Horse " + s.winnerHorse() + "."
                : (iWon ? "Congratulations! You (" + s.winnerClient() + ") selected Horse " + s.winnerHorse() + "!"
                   : s.winnerClient() + " wins because they selected Horse " + s.winnerHorse() + ".");

        outcomeLabel.setText(outcomeText);
        outcomeLabel.setFont(Font.font("System", iWon ? FontWeight.BOLD : FontWeight.NORMAL, 14));
        outcomeLabel.setTextFill(iWon ? Color.web("#15803d") : Color.web("#334155"));
        timeLabel.setText(String.format(Locale.US, "Official Race Time: %.2f seconds", seconds));
    }

    @FXML
    private void handleNewRace() {
        if (onNewRace != null) {
            onNewRace.run();
        }
    }

    @FXML
    private void handleClose() {
        if (onClose != null) {
            onClose.run();
        }
    }
}