package ua.kpi.coursework.irc.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Компонент дерева IRC-стану: сервер → канал → учасник. Composite-вузли
 * ({@link ChatServer}, {@link ChatChannel}) містять дітей, а
 * {@link ChatMember} є листком.
 */
public class ChatComponent {
    private final String name;
    private final List<ChatComponent> children = new ArrayList<>();

    protected ChatComponent(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Ім'я IRC-компонента не може бути порожнім");
        }
        if (name.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Ім'я IRC-компонента не може містити пробілів");
        }
        this.name = name;
    }

    public String name() {
        return name;
    }

    public synchronized List<ChatComponent> children() {
        return List.copyOf(children);
    }

    public synchronized List<String> childNames() {
        return children.stream().map(ChatComponent::name).toList();
    }

    public synchronized void add(ChatComponent child) {
        Objects.requireNonNull(child, "child");
        if (children.stream().noneMatch(existing ->
                existing.name().equalsIgnoreCase(child.name()))) {
            children.add(child);
        }
    }

    public synchronized boolean remove(String childName) {
        return children.removeIf(child -> child.name().equalsIgnoreCase(childName));
    }

    public synchronized Optional<ChatComponent> child(String childName) {
        return children.stream()
                .filter(child -> child.name().equalsIgnoreCase(childName))
                .findFirst();
    }

    public synchronized void clearChildren() {
        children.clear();
    }
}
