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
        Settings effective = Settings.defaults();
        if (store != null) {
            try {
                effective = resolveStartupSettings(store, options, owner);
            } catch (SettingsStoreException e) {
                output.writeLine("Не вдалося завантажити збережені налаштування: " + e.getMessage());
                effective = options.applyTo(Settings.defaults());
            }
        } else {
            effective = options.applyTo(Settings.defaults());
        }

        IrcClient client = new IrcClient(effective);
        ProfileKey key = ProfileKey.of(owner, effective);
        SettingsSaver settingsSaver =
                store == null ? null : new SettingsSaver(store, key, output);
        if (settingsSaver != null) {
            client.setSettingsChangeListener(change ->
                    settingsSaver.save(change, "Нік збережено в профілі."));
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

    /**
     * Враховує пріоритет defaults < останній профіль < CLI. Якщо CLI вибирає
     * інший IRC-сервер, завантажується саме профіль цього сервера.
     */
    static Settings resolveStartupSettings(SettingsStore store, LaunchOptions options,
                                           String owner) throws SettingsStoreException {
        Optional<Settings> last = store.loadLastSelected(owner);
        Settings effective = options.applyTo(last.orElse(Settings.defaults()));
        ProfileKey target = ProfileKey.of(owner, effective);
        ProfileKey lastKey = last.map(settings -> ProfileKey.of(owner, settings)).orElse(null);

        if (!target.equals(lastKey)) {
            Optional<Settings> selected = store.load(target);
            if (selected.isPresent()) {
                effective = options.applyTo(selected.get());
            } else if (last.isPresent()) {
                effective = options.applyTo(Settings.defaults());
            }
        }
        return effective;
    }

    private static SettingsStore openStore(LaunchOptions options) {
        Optional<URI> apiUri = options.apiUri();
        if (apiUri.isPresent()) {
            try {
                ApiConfig api = new ApiConfig(apiUri.get(), Duration.ofSeconds(10));
                return RemoteSettingsStore.open(api, DefaultTokenStore.create());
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
