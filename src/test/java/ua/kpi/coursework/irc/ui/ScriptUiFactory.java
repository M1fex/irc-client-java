package ua.kpi.coursework.irc.ui;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class ScriptUiFactory implements UiFactory {
    private final Iterator<String> commands;
    private final List<String> messages = new ArrayList<>();

    public ScriptUiFactory(List<String> commands) {
        this.commands = commands.iterator();
    }

    @Override
    public CommandInput createInput() {
        return () -> commands.hasNext() ? commands.next() : null;
    }

    @Override
    public MessageOutput createOutput() {
        return messages::add;
    }

    public List<String> messages() {
        return List.copyOf(messages);
    }
}