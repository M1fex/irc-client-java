package ua.kpi.coursework.irc.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Composite-вузол каналу: містить учасників. */
public final class ChatChannel extends ChatComponent {
    public ChatChannel(String name) {
        super(name);
    }

    public synchronized void addMember(String nickname) {
        String normalized = normalize(nickname);
        if (normalized == null || normalized.isEmpty()) {
            return;
        }
        if (children().stream().noneMatch(child ->
                child.name().equalsIgnoreCase(normalized))) {
            add(new ChatMember(normalized));
        }
    }

    public synchronized void addMembers(String names) {
        if (names == null || names.isBlank()) {
            return;
        }
        for (String name : names.strip().split("\\s+")) {
            addMember(name);
        }
    }

    public synchronized void removeMember(String nickname) {
        if (nickname != null) {
            remove(normalize(nickname));
        }
    }

    public synchronized void renameMember(String oldName, String newName) {
        String normalizedOld = normalize(oldName);
        String normalizedNew = normalize(newName);
        if (normalizedOld == null || normalizedNew == null) {
            return;
        }
        Optional<ChatComponent> existing = child(normalizedOld);
        if (existing.isEmpty()) {
            return;
        }
        if (child(normalizedNew).isPresent()) {
            remove(normalizedOld);
            return;
        }
        remove(normalizedOld);
        add(new ChatMember(normalizedNew));
    }

    public synchronized List<String> memberNames() {
        List<String> names = new ArrayList<>();
        for (ChatComponent child : children()) {
            names.add(child.name());
        }
        return List.copyOf(names);
    }

    private static String normalize(String nickname) {
        if (nickname == null) {
            return null;
        }
        String value = nickname.strip();
        while (!value.isEmpty() && "@+%&~".indexOf(value.charAt(0)) >= 0) {
            value = value.substring(1);
        }
        return value;
    }
}
