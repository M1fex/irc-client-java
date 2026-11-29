package ua.kpi.coursework.irc.ui;

public interface UiFactory {
    CommandInput createInput();
    MessageOutput createOutput();
}