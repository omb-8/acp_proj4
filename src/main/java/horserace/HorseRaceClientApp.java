package horserace;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.util.List;

public final class HorseRaceClientApp extends Application {

    @Override
    public void start(Stage stage) throws Exception {
        List<String> args = getParameters().getRaw();
        String initialHost = args.size() > 0 ? args.get(0) : Protocol.DEFAULT_HOST;
        String initialPort = args.size() > 1 ? args.get(1) : Integer.toString(Protocol.DEFAULT_PORT);

        FXMLLoader loader = new FXMLLoader(getClass().getResource("/horserace/horse_race.fxml"));
        Parent root = loader.load();

        HorseRaceController controller = loader.getController();
        RaceClientModel model = new RaceClientModel();
        RaceClient client = new RaceClient(controller);

        controller.initSession(model, client, initialHost, initialPort);

        Scene scene = new Scene(root);
        stage.setTitle("Shared Horse Race - JavaFX Client");
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> {
            controller.shutdown();
            Platform.exit();
        });
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}