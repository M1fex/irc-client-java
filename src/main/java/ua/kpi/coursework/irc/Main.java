package ua.kpi.coursework.irc;

import java.io.IOException;
import java.util.Scanner;

import ua.kpi.coursework.irc.client.ConsoleCommandHandler;
import ua.kpi.coursework.irc.client.IrcClient;
import ua.kpi.coursework.irc.ui.CommandInput;
import ua.kpi.coursework.irc.ui.ConsoleUiFactory;
import ua.kpi.coursework.irc.ui.UiFactory;

public class Main {
    public static void main(String[] args) throws IOException {
        try (Scanner scanner = new Scanner(System.in)) {
            run(new ConsoleUiFactory(scanner));
        }
    }

    static void run(UiFactory uiFactory) throws IOException {
        CommandInput input = uiFactory.createInput();
        IrcClient client = new IrcClient();
        ConsoleCommandHandler handler =
                new ConsoleCommandHandler(client, uiFactory.createOutput());

        try {
            while (true) {
                String line = input.readLine();
                if (line == null || !handler.handle(line.strip())) {
                    return;
                }
            }
        } finally {
            client.disconnect();
        }
    }
}