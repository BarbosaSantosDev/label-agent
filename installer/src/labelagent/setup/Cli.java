package labelagent.setup;

/**
 * Modo sem tela, para testar a lógica real no Windows (CI ou suporte):
 *   java -cp setup.jar labelagent.setup.Main --cli detect|install|uninstall
 */
final class Cli {

    private Cli() {}

    static int run(String[] args) {
        String action = args.length > 1 ? args[1] : "detect";
        AgentManager agent = AgentManager.create();
        try {
            switch (action) {
                case "detect" -> {
                    AgentManager.Status st = agent.detect();
                    System.out.println("installed=" + st.installed() + " running=" + st.running()
                            + " version=" + st.installedVersion() + " source=" + st.source()
                            + " bundled=" + agent.bundledVersion());
                }
                case "install" -> agent.install(msg -> System.out.println("- " + msg));
                case "uninstall" -> agent.uninstall(msg -> System.out.println("- " + msg));
                default -> {
                    System.err.println("ação desconhecida: " + action);
                    return 2;
                }
            }
            return 0;
        } catch (Exception e) {
            System.out.println("ERRO: " + e.getMessage());
            e.printStackTrace(System.out);
            return 1;
        }
    }
}
