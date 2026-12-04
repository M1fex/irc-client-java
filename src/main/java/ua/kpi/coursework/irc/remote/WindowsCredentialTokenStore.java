package ua.kpi.coursework.irc.remote;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Зберігає токен у Windows Credential Manager (сховище PasswordVault).
 * Кожен базовий URL API має окремий запис. Відсутність запису, помилка
 * читання й тайм-аут розрізняються, щоб клієнт не реєстрував нову
 * інсталяцію через тимчасову помилку.
 */
public final class WindowsCredentialTokenStore implements TokenStore {
    private static final String RESOURCE = "IrcClientSettings";
    private static final int NOT_FOUND = 3;
    private static final String POWERSHELL_HEADER = """
            $ErrorActionPreference = 'Stop'
            [Windows.Security.Credentials.PasswordVault,Windows.Security.Credentials,ContentType=WindowsRuntime] | Out-Null
            $vault = New-Object Windows.Security.Credentials.PasswordVault
            """;

    private final String username;

    public WindowsCredentialTokenStore() {
        this("installation-token");
    }

    /** @param scope стабільне ім'я простору, наприклад хеш базового URL API */
    public WindowsCredentialTokenStore(String scope) {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException("Прострір токена не може бути порожнім");
        }
        this.username = "installation-token@" + scope;
    }

    @Override
    public Optional<String> load() throws IOException {
        String script = POWERSHELL_HEADER + """
                $found = @()
                try {
                    $found = @($vault.FindAllByResource('%s') | Where-Object { $_.UserName -eq '%s' })
                } catch {
                    [Console]::Error.Write($_.Exception.Message)
                    exit 4
                }
                if ($found.Count -eq 0) { exit 3 }
                try {
                    $credential = $found[0]
                    $credential.RetrievePassword()
                    [Console]::Out.Write($credential.Password)
                } catch {
                    [Console]::Error.Write($_.Exception.Message)
                    exit 4
                }
                """.formatted(RESOURCE, username);
        ProcessResult result = run(script, "");
        if (result.exitCode() == NOT_FOUND) {
            return Optional.empty();
        }
        if (result.exitCode() != 0) {
            throw new IOException("Windows Credential Manager: " + result.output().strip());
        }
        String token = result.output().strip();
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
                try {
                    @($vault.FindAllByResource('%s') | Where-Object { $_.UserName -eq '%s' }) | ForEach-Object { $vault.Remove($_) }
                } catch {
                    [Console]::Error.Write($_.Exception.Message)
                    exit 4
                }
                try {
                    $credential = New-Object -TypeName 'Windows.Security.Credentials.PasswordCredential' -ArgumentList @('%s', '%s', $token)
                    $vault.Add($credential)
                } catch {
                    [Console]::Error.Write($_.Exception.Message)
                    exit 4
                }
                """.formatted(RESOURCE, username, RESOURCE, username);
        ProcessResult result = run(script, token);
        if (result.exitCode() != 0) {
            throw new IOException("Windows Credential Manager: " + result.output().strip());
        }
    }

    @Override
    public void clear() throws IOException {
        String script = POWERSHELL_HEADER + """
                try {
                    @($vault.FindAllByResource('%s') | Where-Object { $_.UserName -eq '%s' }) | ForEach-Object { $vault.Remove($_) }
                } catch {
                    [Console]::Error.Write($_.Exception.Message)
                    exit 4
                }
                """.formatted(RESOURCE, username);
        ProcessResult result = run(script, "");
        if (result.exitCode() != 0) {
            throw new IOException("Windows Credential Manager: " + result.output().strip());
        }
    }

    private static ProcessResult run(String script, String stdin) throws IOException {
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
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProcessResult(process.exitValue(), output);
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
