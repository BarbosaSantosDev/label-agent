package labelagent.setup;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Wizard: verifica o LabelAgent instalado e instala, atualiza ou desinstala. */
public final class SetupApp extends Application {

    static final String SITE_URL = "https://label.bonaalimentos.com.br";

    /** Definido pelo Main quando não conseguiu reabrir como administrador. */
    static volatile boolean needsAdmin = false;

    private enum Action { INSTALL, UPDATE, REINSTALL, UNINSTALL }

    private final AgentManager agent = AgentManager.create();
    private final List<Label> steps = List.of(
            new Label("1  Verificar"), new Label("2  Instalar"), new Label("3  Concluir"));

    private BorderPane content;
    private HBox buttons;
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;

        VBox side = new VBox(6);
        side.getStyleClass().add("side");
        Label brand = new Label("LabelFlow");
        brand.getStyleClass().add("brand");
        Label product = new Label("Printer Agent");
        product.getStyleClass().add("product");
        VBox stepBox = new VBox(14);
        stepBox.setPadding(new Insets(36, 0, 0, 0));
        steps.forEach(s -> s.getStyleClass().add("step"));
        stepBox.getChildren().addAll(steps);
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        Label version = new Label("Instalador " + agent.bundledVersion());
        version.getStyleClass().add("side-muted");
        side.getChildren().addAll(brand, product, stepBox, spacer, version);

        content = new BorderPane();
        content.getStyleClass().add("content");
        buttons = new HBox(10);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        buttons.setPadding(new Insets(16, 0, 0, 0));
        content.setBottom(buttons);

        BorderPane root = new BorderPane();
        root.setLeft(side);
        root.setCenter(content);

        Scene scene = new Scene(root, 700, 470);
        scene.getStylesheets().add("data:text/css;base64,"
                + Base64.getEncoder().encodeToString(CSS.getBytes(StandardCharsets.UTF_8)));
        stage.setScene(scene);
        stage.setTitle("LabelAgent " + agent.bundledVersion() + " - Instalador");
        stage.setResizable(false);
        stage.show();

        if (needsAdmin) {
            showNeedsAdmin();
        } else {
            detect();
        }
    }

    // ---------- páginas ----------

    private void detect() {
        setStep(0);
        page("Verificando este computador",
                "Procurando um LabelAgent já instalado...",
                centered(new ProgressIndicator()));
        setButtons(cancelButton());

        Task<AgentManager.Status> task = new Task<>() {
            @Override
            protected AgentManager.Status call() {
                return agent.detect();
            }
        };
        task.setOnSucceeded(e -> showChoice(task.getValue()));
        task.setOnFailed(e -> showChoice(new AgentManager.Status(false, false, null, "none")));
        start(task);
    }

    private void showChoice(AgentManager.Status st) {
        setStep(0);
        String bundled = agent.bundledVersion();
        String installed = st.installedVersion();

        GridPane info = new GridPane();
        info.getStyleClass().add("card");
        info.setHgap(24);
        info.setVgap(8);
        addRow(info, 0, "Agent instalado", st.installed() ? "Sim" : "Não");
        if (st.installed()) {
            addRow(info, 1, "Versão instalada",
                    installed == null || installed.equals("?") ? "desconhecida (antiga)" : installed);
            addRow(info, 2, "Situação", st.running() ? "Rodando" : "Parado");
        }
        addRow(info, st.installed() ? 3 : 1, "Versão deste instalador", bundled);

        String title;
        String subtitle;
        List<Action> options;
        if (!st.installed()) {
            title = "Instalar o LabelAgent";
            subtitle = "O agent não está instalado. Ele é o que permite imprimir as etiquetas pelo LabelFlow.";
            options = List.of(Action.INSTALL);
        } else {
            int cmp = Versions.compare(installed, bundled);
            if (cmp < 0) {
                title = "Existe uma versão antiga instalada";
                subtitle = "Recomendado: atualizar para a versão " + bundled + ". A versão antiga é removida antes.";
                options = List.of(Action.UPDATE, Action.UNINSTALL);
            } else if (cmp == 0) {
                title = "O LabelAgent já está atualizado";
                subtitle = "Nada a fazer. Se a impressão não funciona, você pode reinstalar.";
                options = List.of(Action.REINSTALL, Action.UNINSTALL);
            } else {
                title = "Existe uma versão mais nova instalada";
                subtitle = "A versão instalada é mais nova que a deste instalador.";
                options = List.of(Action.REINSTALL, Action.UNINSTALL);
            }
        }

        ToggleGroup group = new ToggleGroup();
        VBox radios = new VBox(8);
        for (Action a : options) {
            RadioButton rb = new RadioButton(label(a, bundled));
            rb.setUserData(a);
            rb.setToggleGroup(group);
            radios.getChildren().add(rb);
        }
        group.selectToggle(group.getToggles().get(0));

        VBox body = new VBox(18, info);
        if (options.size() > 1) {
            body.getChildren().add(radios);
        }
        page(title, subtitle, body);

        Button go = primary(options.size() == 1 ? label(options.get(0), bundled) : "Continuar");
        go.setOnAction(e -> run((Action) group.getSelectedToggle().getUserData()));
        setButtons(cancelButton(), go);
    }

    private void run(Action action) {
        setStep(1);
        boolean removing = action == Action.UNINSTALL;
        ProgressBar bar = new ProgressBar();
        bar.setMaxWidth(Double.MAX_VALUE);
        TextArea log = new TextArea();
        log.setEditable(false);
        log.setWrapText(true);
        VBox.setVgrow(log, Priority.ALWAYS);
        page(removing ? "Desinstalando" : "Instalando o LabelAgent " + agent.bundledVersion(),
                "Aguarde. Não feche esta janela.", new VBox(12, bar, log));
        setButtons();

        Consumer<String> append = msg -> Platform.runLater(() -> log.appendText("• " + msg + "\n"));
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                if (removing) {
                    agent.uninstall(append);
                } else {
                    agent.install(append);
                }
                return null;
            }
        };
        task.setOnSucceeded(e -> showDone(action, null, log.getText()));
        task.setOnFailed(e -> showDone(action, task.getException(), log.getText()));
        start(task);
    }

    private void showDone(Action action, Throwable error, String logText) {
        setStep(2);
        if (error != null) {
            TextArea log = new TextArea(logText + "✖ " + error.getMessage());
            log.setEditable(false);
            log.setWrapText(true);
            Label msg = new Label(error.getMessage());
            msg.getStyleClass().add("error");
            msg.setWrapText(true);
            Label logPath = new Label("Log completo para o suporte: "
                    + java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "LabelAgentSetup.log"));
            logPath.getStyleClass().add("muted");
            logPath.setWrapText(true);
            page("Não deu certo", "A operação parou no meio. Detalhes:", new VBox(12, msg, log, logPath));
            Button retry = primary("Tentar de novo");
            retry.setOnAction(e -> detect());
            setButtons(closeButton(), retry);
            return;
        }

        if (action == Action.UNINSTALL) {
            page("LabelAgent removido",
                    "O serviço e os arquivos foram removidos deste computador.",
                    bigCheck());
            setButtons(primaryClose());
            return;
        }

        Label next = new Label("""
                O agent está rodando e vai iniciar sozinho junto com o Windows.

                Agora é só entrar no LabelFlow e imprimir. Se a página já estava aberta, \
                recarregue (F5) para ela reconhecer a impressora.""");
        next.setWrapText(true);
        page("Tudo pronto!", "LabelAgent " + agent.bundledVersion() + " instalado.",
                new VBox(18, bigCheck(), next));
        Button open = primary("Abrir o LabelFlow");
        open.setOnAction(e -> {
            getHostServices().showDocument(SITE_URL);
            Platform.exit();
        });
        setButtons(closeButton(), open);
    }

    private void showNeedsAdmin() {
        setStep(0);
        Label msg = new Label("""
                Para instalar o serviço de impressão o Windows precisa da sua permissão.

                Clique em "Pedir permissão" e responda "Sim" na janela do Windows.""");
        msg.setWrapText(true);
        page("Permissão de administrador", "O instalador está sem permissão de administrador.", msg);
        Button retry = primary("Pedir permissão");
        retry.setOnAction(e -> {
            if (WindowsAgentManager.relaunchAsAdmin()) {
                Platform.exit();
            }
        });
        setButtons(closeButton(), retry);
    }

    // ---------- helpers de layout ----------

    private void page(String title, String subtitle, Node body) {
        Label t = new Label(title);
        t.getStyleClass().add("title");
        t.setWrapText(true);
        Label s = new Label(subtitle);
        s.getStyleClass().add("subtitle");
        s.setWrapText(true);
        VBox header = new VBox(6, t, s);
        header.setPadding(new Insets(0, 0, 20, 0));
        content.setTop(header);
        content.setCenter(body);
    }

    private void setStep(int index) {
        for (int i = 0; i < steps.size(); i++) {
            steps.get(i).getStyleClass().removeAll("step-active", "step-done");
            if (i == index) {
                steps.get(i).getStyleClass().add("step-active");
            } else if (i < index) {
                steps.get(i).getStyleClass().add("step-done");
            }
        }
    }

    private void setButtons(Button... bs) {
        buttons.getChildren().setAll(bs);
    }

    private static String label(Action a, String bundled) {
        return switch (a) {
            case INSTALL -> "Instalar";
            case UPDATE -> "Atualizar para a versão " + bundled;
            case REINSTALL -> "Reinstalar a versão " + bundled;
            case UNINSTALL -> "Desinstalar o LabelAgent";
        };
    }

    private static void addRow(GridPane grid, int row, String key, String value) {
        Label k = new Label(key);
        k.getStyleClass().add("muted");
        Label v = new Label(value);
        v.getStyleClass().add("strong");
        grid.addRow(row, k, v);
    }

    private static Node centered(Node n) {
        VBox box = new VBox(n);
        box.setAlignment(Pos.CENTER);
        return box;
    }

    private static Node bigCheck() {
        Label check = new Label("✔");
        check.getStyleClass().add("check");
        return check;
    }

    private Button primary(String text) {
        Button b = new Button(text);
        b.getStyleClass().add("primary");
        b.setDefaultButton(true);
        return b;
    }

    private Button primaryClose() {
        Button b = primary("Concluir");
        b.setOnAction(e -> Platform.exit());
        return b;
    }

    private Button closeButton() {
        Button b = new Button("Fechar");
        b.setOnAction(e -> Platform.exit());
        return b;
    }

    private Button cancelButton() {
        Button b = new Button("Cancelar");
        b.setCancelButton(true);
        b.setOnAction(e -> Platform.exit());
        return b;
    }

    private static void start(Task<?> task) {
        Thread t = new Thread(task, "setup-worker");
        t.setDaemon(true);
        t.start();
    }

    // Cores do LabelFlow (src/styles/theme.css do front).
    private static final String CSS = """
            .root { -fx-font-family: "Segoe UI", "Inter", sans-serif; -fx-font-size: 13px; -fx-background-color: #f2efe6; }
            .side { -fx-background-color: #111111; -fx-padding: 28 24 20 24; -fx-pref-width: 200; }
            .brand { -fx-text-fill: #ffffff; -fx-font-size: 22px; -fx-font-weight: bold; }
            .product { -fx-text-fill: #ff5a1f; -fx-font-size: 13px; -fx-font-weight: bold; }
            .step { -fx-text-fill: #8c8a84; -fx-font-size: 13px; }
            .step-active { -fx-text-fill: #ffffff; -fx-font-weight: bold; }
            .step-done { -fx-text-fill: #3dd68c; }
            .side-muted { -fx-text-fill: #8c8a84; -fx-font-size: 11px; }
            .content { -fx-padding: 32 32 24 32; }
            .title { -fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #111111; }
            .subtitle, .muted { -fx-text-fill: #5c5a55; }
            .strong { -fx-font-weight: bold; -fx-text-fill: #111111; }
            .card { -fx-background-color: #ffffff; -fx-padding: 16 18; -fx-background-radius: 6;
                    -fx-border-color: #dedad0; -fx-border-radius: 6; }
            .error { -fx-text-fill: #b3370a; -fx-font-weight: bold; }
            .check { -fx-text-fill: #3dd68c; -fx-font-size: 44px; }
            .button { -fx-background-color: #ffffff; -fx-border-color: #111111; -fx-border-radius: 6;
                      -fx-background-radius: 6; -fx-padding: 8 18; -fx-cursor: hand; -fx-text-fill: #111111; }
            .button:hover { -fx-background-color: #f2efe6; }
            .button.primary { -fx-background-color: #ff5a1f; -fx-border-color: #ff5a1f; -fx-text-fill: #ffffff;
                              -fx-font-weight: bold; }
            .button.primary:hover { -fx-background-color: #e84c14; -fx-border-color: #e84c14; }
            .radio-button { -fx-text-fill: #111111; }
            .radio-button:selected .radio { -fx-background-color: #ff5a1f; }
            .progress-bar > .bar { -fx-background-color: #ff5a1f; }
            .progress-indicator { -fx-progress-color: #ff5a1f; }
            .text-area { -fx-font-family: "Consolas", monospace; -fx-font-size: 12px; }
            """;
}
