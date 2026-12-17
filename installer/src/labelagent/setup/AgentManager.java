package labelagent.setup;

import java.util.function.Consumer;

/** Detecta, instala e remove o LabelAgent. Implementação real só no Windows. */
public interface AgentManager {

    /** Estado atual do agent na máquina. installedVersion é null quando não dá para saber. */
    record Status(boolean installed, boolean running, String installedVersion) {}

    Status detect();

    /** Instala ou atualiza (remove a versão anterior antes). Lança exceção em caso de falha. */
    void install(Consumer<String> log) throws Exception;

    void uninstall(Consumer<String> log) throws Exception;

    /** Versão do label-agent.exe embutido neste instalador. */
    String bundledVersion();

    static AgentManager create() {
        String simulate = System.getProperty("labelagent.simulate");
        if (simulate != null) {
            return new SimulatedAgentManager(simulate);
        }
        return new WindowsAgentManager();
    }
}
