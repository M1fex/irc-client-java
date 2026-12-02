package ua.kpi.coursework.irc.client;

import java.io.IOException;
import java.time.Duration;
import java.util.function.Consumer;

import ua.kpi.coursework.irc.settings.Settings;
import ua.kpi.coursework.irc.settings.SettingsChange;
import ua.kpi.coursework.irc.ui.MessageOutput;

public class ConsoleCommandHandler {
    private final IrcClient client;
    private final MessageOutput output;
    private final SettingsSaver settingsSaver;

    public ConsoleCommandHandler(IrcClient client, MessageOutput output) {
        this(client, output, null);
    }

    public ConsoleCommandHandler(IrcClient client, MessageOutput output, SettingsSaver settingsSaver) {
        this.client = client;
        this.output = output;
        this.settingsSaver = settingsSaver;
    }

    public boolean handle(String command){
        String[] commandParts = command.strip().split("\\s+", 2);
        String commandName = commandParts[0];
        String arguments = commandParts.length > 1 ? commandParts[1] : "";

        switch (commandName) {
            case "/help" -> {
                output.writeLine("/help - список команд");
                output.writeLine("/server <хост> <порт> - зміна параметрів сервера");
                output.writeLine("/nick <нік> - зміна псевдоніма");
                output.writeLine("/user <ім’я> <опис> - зміна даних користувача");
                output.writeLine("/connect - підключення до сервера");
                output.writeLine("/disconnect - закриття з’єднання без виходу");
                output.writeLine("/join <канал> - приєднання до каналу");
                output.writeLine("/part <канал> - вихід із каналу");
                output.writeLine("/channels - список каналів");
                output.writeLine("/msg <канал> <текст> - надсилання повідомлення до каналу");
                output.writeLine("/info <канал> - інформація про канал");
                output.writeLine("/quit - вихід із системи");
                return true;
            }
            case "/server" -> {
                try {
                    String[] serverArguments = arguments.strip().split("\\s+");
                    if (serverArguments.length != 2) {
                        throw new IllegalArgumentException();
                    }

                    String host = serverArguments[0];
                    int port = Integer.parseInt(serverArguments[1]);
                    if (client.isConnected()) {
                        output.writeLine("Спочатку виконайте /disconnect.");
                        return true;
                    }

                    if (settingsSaver == null) {
                        client.setServer(host, port);
                        output.writeLine("Налаштування сервера оновлено.");
                        return true;
                    }

                    SettingsSaver.Selection selection = settingsSaver.selectServer(
                            host, port, SettingsSaver.DEFAULT_SELECTION_TIMEOUT);
                    client.applySettings(selection.settings());
                    output.writeLine("Сервер вибрано: " + host + ":" + port + ".");
                    output.writeLine(selection.profileFound()
                            ? "Профіль сервера завантажено."
                            : "Профіль для цього сервера не знайдено, використано початкові значення.");
                    if (selection.warning() != null && !selection.warning().isBlank()) {
                        output.writeLine("Увага: " + selection.warning());
                    }
                } catch (IllegalArgumentException e) {
                    output.writeLine("Некоректні параметри сервера. Використання: /server <хост> <порт від 1 до 65535>.");
                }
                return true;
            }
            case "/nick" -> {
                try {
                    if (client.isRegistered()) {
                        client.requestNicknameChange(arguments);
                        output.writeLine("Запит на зміну ніку надіслано.");
                    } else {
                        client.setNickname(arguments);
                        persist(SettingsChange.nickname(arguments), "Нік збережено.", "Нік оновлено.");
                    }
                } catch (IllegalArgumentException e) {
                    output.writeLine("Некоректний нік. Використання: /nick <нік без пробілів>.");
                } catch (IllegalStateException e) {
                    output.writeLine("Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося надіслати запит на зміну ніку.");
                }
                return true;
            }
            case "/user" -> {
                String[] userArguments = arguments.strip().split("\\s+", 2);
                if (userArguments.length != 2
                        || userArguments[0].isBlank()
                        || userArguments[1].isBlank()) {
                    output.writeLine("Використання: /user <ім’я без пробілів> <опис>");
                    return true;
                }

                String username = userArguments[0];
                String realname = userArguments[1].strip();
                try {
                    client.setUser(username, realname);
                } catch (IllegalArgumentException e) {
                    output.writeLine("Некоректні дані користувача. "
                            + "Використання: /user <ім’я без пробілів> <опис>");
                    return true;
                }

                String note = client.isRegistered()
                        ? " Нові дані застосуються після наступного /connect."
                        : "";
                persist(SettingsChange.user(username, realname),
                        "Дані користувача збережено." + note,
                        "Дані користувача оновлено." + note);
                return true;
            }
            case "/join" -> {
                try {
                    client.joinChannel(arguments.strip());
                    output.writeLine("Запит на приєднання до #coursework надіслано.");
                } catch (IllegalArgumentException e) {
                    output.writeLine("Використання: /join #канал");
                } catch (IllegalStateException e) {
                    output.writeLine("Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося надіслати запит на приєднання.");
                }
                return true;
            }
            case "/part" -> {
                try {
                    client.partChannel(arguments.strip());
                    output.writeLine("Запит на вихід із #coursework надіслано.");
                } catch (IllegalArgumentException e) {
                    output.writeLine("Використання: /part #канал");
                } catch (IllegalStateException e) {
                    output.writeLine("Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося надіслати запит на вихід.");
                }
                return true;
            }
            case "/channels" -> {
                var channels = client.getChannels();
                if (channels.isEmpty()) {
                    output.writeLine("Ви не приєднані до жодного каналу.");
                } else {
                    output.writeLine("Приєднані канали: " + String.join(", ", channels));
                }
                return true;
            }
            case "/msg" -> {
                String[] messageArguments = arguments.strip().split("\\s+", 2);
                if (messageArguments.length != 2 || messageArguments[1].isBlank()) {
                    output.writeLine("Використання: /msg <канал> <текст>");
                    return true;
                }

                String channel = messageArguments[0];
                String text = messageArguments[1];
                try {
                    client.sendChannelMessage(channel, text);
                    output.writeLine("Повідомлення до " + channel + " надіслано.");
                } catch (IllegalArgumentException e) {
                    output.writeLine("Використання: /msg <канал> <текст>");
                } catch (IllegalStateException e) {
                    output.writeLine("Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося надіслати повідомлення.");
                }
                return true;
            }
            case "/quit" -> {
                if (settingsSaver != null) {
                    settingsSaver.awaitIdle(Duration.ofSeconds(20));
                }
                output.writeLine("Роботу завершено.");
                return false;
            }
            case "/connect" -> {
                try {
                    client.connect();
                    if (settingsSaver != null) {
                        settingsSaver.beginSession();
                    }
                    client.startReading(output);
                    output.writeLine("TCP-з’єднання встановлено.");
                } catch (IllegalStateException e) {
                    output.writeLine("З’єднання вже відкрите.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося підключитися до сервера.");
                }
                return true;
            }
            case "/disconnect" -> {
                if (!client.isConnected()) {
                    output.writeLine("З’єднання не відкрито.");
                    return true;
                }
                try {
                    client.disconnect();
                    if (settingsSaver != null) {
                        settingsSaver.endSession();
                    }
                    output.writeLine("З’єднання закрито.");
                } catch (IOException e) {
                    output.writeLine("Не вдалося закрити з’єднання.");
                }
                return true;
            }
            case "/info" -> {
                try {
                    client.getChannelInfo(arguments.strip());
                    output.writeLine("Запит інформації про канал " + arguments.strip() + " надіслано.");
                } catch (IllegalArgumentException e) {
                    output.writeLine("Використання: /info <канал>");
                } catch (IllegalStateException e) {
                    if (!client.isRegistered()) {
                        output.writeLine("Спочатку виконайте /connect і дочекайтеся підтвердження реєстрації.");
                    } else {
                        output.writeLine(e.getMessage());
                    }
                } catch (IOException e) {
                    output.writeLine("Не вдалося отримати інформацію про канал.");
                }
                return true;
            }
            default -> {
                output.writeLine("Невідома команда.");
                return true;
            }
        }
    }

    private void persist(SettingsChange change, String savedMessage, String withoutStoreMessage) {
        persist(change, savedMessage, withoutStoreMessage, null);
    }

    private void persist(SettingsChange change, String savedMessage, String withoutStoreMessage,
                         Consumer<Settings> onSaved) {
        if (settingsSaver == null) {
            output.writeLine(withoutStoreMessage);
        } else {
            settingsSaver.save(change, savedMessage, onSaved);
        }
    }
}
