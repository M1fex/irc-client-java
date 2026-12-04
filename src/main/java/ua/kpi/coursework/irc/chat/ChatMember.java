package ua.kpi.coursework.irc.chat;

/** Листок Composite-дерева: учасник каналу. */
public final class ChatMember extends ChatComponent {
    public ChatMember(String nickname) {
        super(nickname);
    }

    @Override
    public synchronized void add(ChatComponent child) {
        throw new UnsupportedOperationException("Учасник не може містити дочірніх компонентів");
    }
}
