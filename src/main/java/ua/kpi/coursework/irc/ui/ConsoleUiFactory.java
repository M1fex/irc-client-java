package ua.kpi.coursework.irc.ui;

import java.util.Scanner;

public class ConsoleUiFactory implements UiFactory {
    private final Scanner scanner;

    public ConsoleUiFactory(Scanner scanner) {
        this.scanner = scanner;
    }

    @Override
    public CommandInput createInput() {
        return new ConsoleInput(scanner);
    }

    @Override
    public MessageOutput createOutput() {
        return new ConsoleOutput();
    }
}