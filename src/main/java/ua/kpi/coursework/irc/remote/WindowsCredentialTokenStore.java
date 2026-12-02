package ua.kpi.coursework.irc.remote;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Зберігає токен у Windows Credential Manager (сховище PasswordVault).
 * Токен не потрапляє до файлів проєкту й не передається через аргументи
 * командного рядка: він надсилається PowerShell через стандартний ввід.
 */
public final class WindowsCredentialTokenStore implements TokenStore {
    private static final String RESOURCE = "IrcClientSettings";
    private static final String USERNAME = "installation-token";
    private static final String POWERSHELL_HEADER = """
            $ErrorActionPreference = 'Stop'
            [Windows.Security.Credentials.PasswordVault,Windows.Security.Credentials,ContentType=WindowsRuntime] | Out-Null
            $vault = New-Object Windows.Security.Credentials.PasswordVault
            """;

    @Override
    public Optional<String> load() throws IOException {
        String script = POWERSHELL_HEADER + """
                try {
                    $credential = $vault.Retrieve('%s', '%s')
                    $credential.RetrievePassword()
                    [Console]::Out.Write($credential.Password)
                } catch {
                }
                """.formatted(RESOURCE, USERNAME);
        String token = run(script, "").strip();
        return token.isEmpty() ? Optional.empty() : Optional.of(token);
    }

    @Override
    public void save(String token) throws IOException {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Токен не може бути порожнім");
        }
        String script = POWERSHELL_HEADER + """
                $token = [Console]::In.ReadToEnd().Trim()
                if ([string]::IsNullOrWhiteSpace($token)) { exit 2 }
                try { $vault.Remove($vault.Retrieve('%s', '%s')) } catch { }
                $credential = New-Object Windows.Security.Credentials.PasswordCredential('%s', '%s', $token)
                $vault.Add($credential)
                """.formatted(RESOURCE, USERNAME, RESOURCE, USERNAME);
        run(script, token);
    }

    @Override
    public void clear() throws IOException {
        String script = POWERSHELL_HEADER + """
                try { $vault.Remove($vault.Retrieve('%s', '%s')) } catch { }
                """.formatted(RESOURCE, USERNAME);
        run(script, "");
    }

    private static String run(String script, String stdin) throws IOException {
        String encoded = Base64.getEncoder().encodeToString(
                script.getBytes(StandardCharsets.UTF_16LE));
        ProcessBuilder builder = new ProcessBuilder(
                "powershell.exe", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        try (var input = process.getOutputStream()) {
            input.write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("PowerShell не завершився за 20 секунд");
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Очікування PowerShell перервано", e);
        }
        if (process.exitValue() != 0) {
            throw new IOException("Windows Credential Manager повернув помилку: " + output.strip());
        }
        return output;
    }
}
