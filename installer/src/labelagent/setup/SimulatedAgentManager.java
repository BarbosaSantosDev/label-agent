package labelagent.setup;

import java.util.function.Consumer;

/**
 * Para testar a interface fora do Windows: -Dlabelagent.simulate=none|old|current|fail
 */
final class SimulatedAgentManager implements AgentManager {

    private final String mode;
    private Status status;

    SimulatedAgentManager(String mode) {
        this.mode = mode;
        this.status = switch (mode) {
            case "old" -> new Status(true, true, "1.1.0", "service");
            case "current" -> new Status(true, true, bundledVersion(), "service");
            default -> new Status(false, false, null, "none");
        };
    }

    @Override
    public Status detect() {
        sleep(800);
        return status;
    }

    @Override
    public void install(Consumer<String> log) throws Exception {
        if (status.installed()) {
            step(log, "Parando o LabelAgent " + status.installedVersion() + "...");
            step(log, "Removendo o serviço antigo...");
        }
        step(log, "Copiando label-agent.exe para C:\\Program Files\\LabelAgent...");
        step(log, "Registrando o serviço do Windows...");
        if ("fail".equals(mode)) {
            throw new IllegalStateException("Simulação de falha ao iniciar o serviço");
        }
        step(log, "Iniciando o serviço...");
        step(log, "Agent respondendo na versão " + bundledVersion());
        status = new Status(true, true, bundledVersion(), "service");
    }

    @Override
    public void uninstall(Consumer<String> log) throws Exception {
        step(log, "Parando o serviço...");
        step(log, "Removendo o serviço e os arquivos...");
        status = new Status(false, false, null, "none");
    }

    @Override
    public String bundledVersion() {
        return "1.3.0";
    }

    private static void step(Consumer<String> log, String msg) {
        log.accept(msg);
        sleep(600);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
