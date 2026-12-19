package labelagent.setup;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Instala o label-agent.exe embutido como serviço do Windows, igual ao install.ps1:
 * serviço "LabelAgent" em C:\Program Files\LabelAgent, início automático, reinício em falha,
 * regra de firewall da porta 7777.
 */
final class WindowsAgentManager implements AgentManager {

    static final String SERVICE = "LabelAgent";
    private static final String HEALTH_URL = "http://localhost:7777/health";
    private static final Pattern VERSION = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]*)\"");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @Override
    public Status detect() {
        String svc;
        try {
            svc = powershell("""
                $s = Get-Service -Name 'LabelAgent' -ErrorAction SilentlyContinue
                if ($s) { 'installed:' + $s.Status } else { 'none' }
                """).trim();
        } catch (Exception e) {
            log("detect: Get-Service falhou: " + e.getMessage());
            svc = "none";
        }
        String svcLine = lastLine(svc);
        boolean service = svcLine.startsWith("installed:");
        boolean running = svcLine.equals("installed:Running");
        String version = healthVersion();
        log("detect: service=" + svc + " health=" + version);
        String source = service ? "service" : version != null ? "port" : "none";
        return new Status(service || version != null, running || version != null, version, source);
    }

    @Override
    public void install(Consumer<String> log) throws Exception {
        Path exe = extractBundledExe();
        try {
            removeService(log);

            log.accept("Copiando label-agent.exe " + bundledVersion() + " para Program Files...");
            powershell("""
                $dir = Join-Path $env:ProgramFiles 'LabelAgent'
                New-Item -ItemType Directory -Force -Path $dir | Out-Null
                $dest = Join-Path $dir 'label-agent.exe'
                for ($i = 0; $i -lt 10; $i++) {
                    try { Copy-Item -LiteralPath %s -Destination $dest -Force; break }
                    catch { if ($i -eq 9) { throw }; Start-Sleep -Milliseconds 500 }
                }
                """.formatted(psQuote(exe.toString())));

            log.accept("Registrando o serviço do Windows...");
            powershell("""
                $exe = Join-Path (Join-Path $env:ProgramFiles 'LabelAgent') 'label-agent.exe'
                New-Service -Name 'LabelAgent' -BinaryPathName ('"' + $exe + '"') `
                    -DisplayName 'Industrial Labels Printer Agent' `
                    -Description 'Agent local para comunicação com impressoras ZPL (LabelFlow).' `
                    -StartupType Automatic | Out-Null
                sc.exe failure LabelAgent reset= 86400 actions= restart/5000/restart/5000/restart/5000 | Out-Null
                """);

            log.accept("Liberando a porta 7777 no firewall...");
            try {
                powershell("""
                    if (-not (Get-NetFirewallRule -DisplayName 'LabelAgent-7777' -ErrorAction SilentlyContinue)) {
                        New-NetFirewallRule -DisplayName 'LabelAgent-7777' -Direction Inbound -LocalPort 7777 `
                            -Protocol TCP -Action Allow | Out-Null
                    }
                    """);
            } catch (IOException e) {
                // O site fala com o agent por localhost; sem a regra a impressão continua funcionando.
                log.accept("Aviso: não foi possível criar a regra de firewall (" + e.getMessage() + "). Seguindo.");
            }

            log.accept("Iniciando o serviço...");
            powershell("Start-Service -Name 'LabelAgent'");

            log.accept("Conferindo se o agent responde em localhost:7777...");
            String running = waitForHealth(Duration.ofSeconds(20));
            if (running == null) {
                throw new IllegalStateException(
                        "O serviço foi instalado, mas o agent não respondeu em localhost:7777. "
                                + "Veja o Visualizador de Eventos do Windows (origem LabelAgent).");
            }
            log.accept("Agent respondendo na versão " + running + ".");
        } finally {
            Files.deleteIfExists(exe);
        }
    }

    @Override
    public void uninstall(Consumer<String> log) throws Exception {
        removeService(log);
        log.accept("Removendo os arquivos e a regra de firewall...");
        powershell("""
            $dir = Join-Path $env:ProgramFiles 'LabelAgent'
            if (Test-Path $dir) { Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue }
            Remove-NetFirewallRule -DisplayName 'LabelAgent-7777' -ErrorAction SilentlyContinue | Out-Null
            """);
        if (healthVersion() != null) {
            log.accept("Atenção: ainda existe um agent respondendo na porta 7777, fora do serviço do Windows.");
        }
    }

    @Override
    public String bundledVersion() {
        try (InputStream in = getClass().getResourceAsStream("/agent/version.txt")) {
            return in == null ? "dev" : new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "dev";
        }
    }

    /** Para e apaga o serviço, se existir, e espera o Windows liberar o nome. */
    private void removeService(Consumer<String> log) throws Exception {
        String exists = lastLine(powershell(
                "if (Get-Service -Name 'LabelAgent' -ErrorAction SilentlyContinue) { 'yes' } else { 'no' }"));
        if (exists.equals("yes")) {
            log.accept("Parando a versão instalada...");
            powershell("""
                $s = Get-Service -Name 'LabelAgent'
                if ($s.Status -ne 'Stopped') {
                    Stop-Service -Name 'LabelAgent' -Force
                    $s.WaitForStatus('Stopped', [TimeSpan]::FromSeconds(20))
                }
                """);
            log.accept("Removendo o serviço antigo...");
            powershell("""
                sc.exe delete LabelAgent | Out-Null
                for ($i = 0; $i -lt 30; $i++) {
                    if (-not (Get-Service -Name 'LabelAgent' -ErrorAction SilentlyContinue)) { break }
                    Start-Sleep -Milliseconds 500
                }
                if (Get-Service -Name 'LabelAgent' -ErrorAction SilentlyContinue) {
                    throw 'O Windows ainda não liberou o serviço antigo. Feche a janela Serviços (services.msc) e tente de novo.'
                }
                """);
        }
        // Agent antigo rodando à mão (fora do serviço) segura a porta 7777 e o arquivo.
        powershell("Get-Process -Name 'label-agent' -ErrorAction SilentlyContinue | Stop-Process -Force");
    }

    private Path extractBundledExe() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/agent/label-agent.exe")) {
            if (in == null) {
                throw new IOException("label-agent.exe não está embutido neste instalador.");
            }
            Path tmp = Files.createTempFile("label-agent-", ".exe");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            return tmp;
        }
    }

    private String waitForHealth(Duration timeout) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < end) {
            String v = healthVersion();
            if (v != null) {
                return v;
            }
            Thread.sleep(1000);
        }
        return null;
    }

    /** Versão informada pelo /health, "?" se respondeu sem versão, null se não respondeu. */
    private String healthVersion() {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(HEALTH_URL)).timeout(Duration.ofSeconds(2)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            log("health: HTTP " + res.statusCode() + " " + res.body().strip());
            if (res.statusCode() != 200) {
                return null;
            }
            if (!res.body().contains("\"LabelAgent\"")) {
                return null; // outro programa usando a porta 7777, não é o agent
            }
            Matcher m = VERSION.matcher(res.body());
            return m.find() ? m.group(1) : "?";
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static final java.nio.file.Path LOG_FILE =
            java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "LabelAgentSetup.log");

    /** Log de diagnóstico em %TEMP%\\LabelAgentSetup.log (o usuário pode mandar para o suporte). */
    static synchronized void log(String msg) {
        try {
            Files.writeString(LOG_FILE, java.time.LocalDateTime.now() + "  " + msg + System.lineSeparator(),
                    StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // log é só ajuda; não pode derrubar a instalação
        }
    }

    /** Roda um script PowerShell (via -EncodedCommand, sem problemas de aspas) e devolve a saída. */
    static String powershell(String script) throws IOException, InterruptedException {
        String full = "$ErrorActionPreference = 'Stop'\n"
                // Sem isso o PowerShell manda registros de progresso ("Preparing modules...") em CLIXML
                + "$ProgressPreference = 'SilentlyContinue'\n"
                + "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n"
                // Erro de verdade vira exceção (catch -> exit 1). Sem o "exit 0" o PowerShell devolve 1
                // sempre que o último comando falhou, mesmo com -ErrorAction SilentlyContinue.
                + "try {\n" + script + "\n} catch {\n"
                + "  [Console]::Out.WriteLine('ERRO: ' + $_.Exception.Message)\n  exit 1\n}\nexit 0\n";
        String encoded = Base64.getEncoder().encodeToString(full.getBytes(StandardCharsets.UTF_16LE));
        Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded)
                .start();
        p.getOutputStream().close();
        // stderr separado (lido em paralelo para não travar o processo); só vai para o log
        java.util.concurrent.CompletableFuture<String> err = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        });
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        log("ps exit=" + code + "\n--- script ---\n" + script.strip() + "\n--- saída ---\n" + out.strip()
                + "\n--- stderr ---\n" + err.join().strip());
        if (code != 0) {
            throw new IOException(cleanError(out));
        }
        return out;
    }

    /** O catch do script escreve "ERRO: mensagem"; é essa linha que interessa. */
    private static String cleanError(String out) {
        for (String line : out.split("\\R")) {
            if (line.startsWith("ERRO: ")) {
                return line.substring(6).trim();
            }
        }
        String trimmed = out.strip();
        return trimmed.isEmpty() ? "Falha ao executar comando do Windows." : trimmed;
    }

    private static String lastLine(String out) {
        String[] lines = out.strip().split("\\R");
        return lines[lines.length - 1].trim();
    }

    static String psQuote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    /** true se o processo atual roda como administrador. */
    static boolean isAdmin() {
        try {
            Process p = new ProcessBuilder("net", "session").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** Reabre este instalador pedindo permissão de administrador (UAC). false se o usuário recusou. */
    static boolean relaunchAsAdmin() {
        String self = System.getProperty("jpackage.app-path");
        if (self == null) {
            self = ProcessHandle.current().info().command().orElse(null);
        }
        if (self == null) {
            return false;
        }
        try {
            powershell("Start-Process -FilePath " + psQuote(self) + " -Verb RunAs");
            return true;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
