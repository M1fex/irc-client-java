package ua.kpi.coursework.irc;

import ua.kpi.coursework.irc.client.ConsoleCommandHandler;
import ua.kpi.coursework.irc.client.IrcClient;
import ua.kpi.coursework.irc.ui.CommandInput;
import ua.kpi.coursework.irc.ui.ConsoleUiFactory;
import ua.kpi.coursework.irc.ui.UiFactory;

import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        try (Scanner scanner = new Scanner(System.in)) {
            run(new ConsoleUiFactory(scanner));
        }
    }

    static void run(UiFactory uiFactory) {
        CommandInput input = uiFactory.createInput();
        IrcClient client = new IrcClient();
        ConsoleCommandHandler handler =
                new ConsoleCommandHandler(client, uiFactory.createOutput());

        while (true) {
            String line = input.readLine();
            if (line == null || !handler.handle(line.strip())) {
                return;
            }
        }
    }
}