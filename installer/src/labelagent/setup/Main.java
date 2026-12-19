package labelagent.setup;

import javafx.application.Application;

/**
 * Ponto de entrada. Fica fora da classe Application para o JavaFX subir pelo classpath.
 * No Windows, se não estiver como administrador, reabre pedindo permissão (UAC).
 */
public final class Main {

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("--cli")) {
            System.exit(Cli.run(args));
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        boolean simulated = System.getProperty("labelagent.simulate") != null;
        if (windows && !simulated && !WindowsAgentManager.isAdmin()) {
            if (WindowsAgentManager.relaunchAsAdmin()) {
                return;
            }
            SetupApp.needsAdmin = true;
        }
        Application.launch(SetupApp.class, args);
    }
}
