package ua.kpi.coursework.irc.ui;

import java.util.Scanner;

public class ConsoleInput implements CommandInput {
    private final Scanner scanner;

    public ConsoleInput(Scanner scanner) {
        this.scanner = scanner;
    }

    @Override
    public String readLine() {
        System.out.print("irc> ");
        return scanner.hasNextLine() ? scanner.nextLine() : null;
    }
}