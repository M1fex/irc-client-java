package ua.kpi.coursework.irc;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Scanner;

import ua.kpi.coursework.irc.client.ConsoleCommandHandler;
import ua.kpi.coursework.irc.client.IrcClient;
import ua.kpi.coursework.irc.client.SettingsSaver;
import ua.kpi.coursework.irc.remote.ApiConfig;
import ua.kpi.coursework.irc.remote.DefaultTokenStore;
import ua.kpi.coursework.irc.remote.RemoteSettingsStore;
import ua.kpi.coursework.irc.settings.DatabaseConfig;
import ua.kpi.coursework.irc.settings.PostgresSettingsStore;
import ua.kpi.coursework.irc.settings.ProfileKey;
import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsAccessException;
import ua.kpi.coursework.irc.settings.SettingsStore;
import ua.kpi.coursework.irc.settings.SettingsStoreException;
import ua.kpi.coursework.irc.ui.CommandInput;
import ua.kpi.coursework.irc.ui.ConsoleUiFactory;
import ua.kpi.coursework.irc.ui.MessageOutput;
import ua.kpi.coursework.irc.ui.UiFactory;

public class Main {
    public static void main(String[] args) {
        LaunchOptions options;
        try {
            options = LaunchOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            return;
        }

        if (options.help()) {
            System.out.println(LaunchOptions.usage());
            return;
        }

        SettingsStore store = openStore(options);
        try (Scanner scanner = new Scanner(System.in)) {
            run(new ConsoleUiFactory(scanner), options, store);
        } catch (IOException e) {
            System.err.println("Помилка введення/виведення: " + e.getMessage());
        }
    }

    /** Запуск без аргументів для наявних тестів і сценаріїв. */
    static void run(UiFactory uiFactory) throws IOException {
        run(uiFactory, LaunchOptions.parse(new String[0], Map.of()), null);
    }

    static void run(UiFactory uiFactory, LaunchOptions options, SettingsStore store)
            throws IOException {
        CommandInput input = uiFactory.createInput();
        MessageOutput output = uiFactory.createOutput();

        String owner = options.profile();
        StartupResult startup = new StartupResult(options.applyTo(Settings.defaults()), null);
        if (store != null) {
            try {
                startup = resolveStartupSettings(store, options, owner);
            } catch (SettingsStoreException e) {
                output.writeLine("Не вдалося завантажити збережені налаштування: " + e.getMessage());
            }
        }
        if (startup.warning() != null && !startup.warning().isBlank()) {
            output.writeLine("Увага: " + startup.warning());
        }
        Settings effective = startup.settings();

        IrcClient client = new IrcClient(effective);
        ProfileKey key = ProfileKey.of(owner, effective);
        SettingsSaver settingsSaver =
                store == null ? null : new SettingsSaver(store, key, output);
        if (settingsSaver != null) {
            client.setSettingsChangeListener(change ->
                    settingsSaver.save(change, "Нік збережено в профілі."));
            client.setDisconnectListener(settingsSaver::endSession);
        }
        ConsoleCommandHandler handler = new ConsoleCommandHandler(client, output, settingsSaver);

        try {
            while (true) {
                String line = input.readLine();
                if (line == null || !handler.handle(line.strip())) {
                    return;
                }
            }
        } finally {
            try {
                client.disconnect();
            } finally {
                if (settingsSaver != null) {
                    settingsSaver.close();
                }
            }
        }
    }

    record StartupResult(Settings settings, String warning) {
    }

    /**
     * Враховує пріоритет defaults < останній вибраний сервер < CLI. Адреса й
     * порт обчислюються один раз; якщо профілю для цієї пари немає, беруться
     * початкові значення, а вибір сервера зберігається окремо.
     */
    static StartupResult resolveStartupSettings(SettingsStore store, LaunchOptions options,
                                                 String owner) throws SettingsStoreException {
        Optional<ProfileKey> lastKey = store.lastSelectedKey(owner);
        String host = options.host() != null
                ? options.host()
                : lastKey.map(ProfileKey::host).orElse(Settings.DEFAULT_HOST);
        int port = options.port() != null
                ? options.port()
                : lastKey.map(ProfileKey::port).orElse(Settings.DEFAULT_PORT);
        ProfileKey target = new ProfileKey(owner, host, port);

        Optional<Settings> profile = store.load(target);
        Settings base = profile.orElseGet(() -> Settings.defaults().withServer(host, port));
        Settings effective = options.applyTo(base);

        String warning = null;
        if (!lastKey.equals(Optional.of(target))) {
            try {
                store.rememberServer(target);
            } catch (SettingsStoreException e) {
                warning = "Не вдалося зберегти вибір сервера: " + e.getMessage();
            }
        }
        return new StartupResult(effective, warning);
    }

    private static SettingsStore openStore(LaunchOptions options) {
        Optional<URI> apiUri = options.apiUri();
        if (apiUri.isPresent()) {
            try {
                ApiConfig api = new ApiConfig(apiUri.get(), Duration.ofSeconds(10));
                return RemoteSettingsStore.open(api, DefaultTokenStore.create(api.baseUri()));
            } catch (IllegalArgumentException e) {
                System.err.println("Некоректна адреса API: " + e.getMessage());
                return null;
            } catch (SettingsAccessException e) {
                System.err.println("Доступ до збережених налаштувань відхилено: " + e.getMessage());
                return null;
            } catch (SettingsStoreException e) {
                System.err.println("Збережені налаштування недоступні: " + e.getMessage());
                return null;
            }
        }

        Optional<DatabaseConfig> config = options.databaseConfig();
        if (config.isEmpty()) {
            return null;
        }

        try {
            return PostgresSettingsStore.open(config.get());
        } catch (SettingsStoreException e) {
            System.err.println("Збережені налаштування недоступні: " + e.getMessage());
            return null;
        }
    }
}
