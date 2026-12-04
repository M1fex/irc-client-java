package ua.kpi.coursework.irc.chat;

import java.util.List;
import java.util.Optional;

/** Корінь Composite-дерева: набір каналів поточного IRC-сеансу. */
public final class ChatServer extends ChatComponent {
    public ChatServer(String name) {
        super(name);
    }

    public synchronized ChatChannel joinChannel(String channelName) {
        Optional<ChatComponent> existing = child(channelName);
        if (existing.isPresent()) {
            return (ChatChannel) existing.get();
        }
        ChatChannel channel = new ChatChannel(channelName);
        add(channel);
        return channel;
    }

    public synchronized boolean partChannel(String channelName) {
        return remove(channelName);
    }

    public synchronized Optional<ChatChannel> channel(String channelName) {
        return child(channelName).map(ChatChannel.class::cast);
    }

    public synchronized List<String> channelNames() {
        return childNames();
    }

    public synchronized void addMember(String channelName, String memberName) {
        channel(channelName).ifPresent(channel -> channel.addMember(memberName));
    }

    public synchronized void addMembers(String channelName, String names) {
        channel(channelName).ifPresent(channel -> channel.addMembers(names));
    }

    public synchronized void removeMember(String channelName, String memberName) {
        channel(channelName).ifPresent(channel -> channel.removeMember(memberName));
    }

    public synchronized void removeMemberEverywhere(String memberName) {
        for (ChatComponent component : children()) {
            ((ChatChannel) component).removeMember(memberName);
        }
    }

    public synchronized void renameMember(String oldName, String newName) {
        for (ChatComponent component : children()) {
            ((ChatChannel) component).renameMember(oldName, newName);
        }
    }

    public synchronized List<String> members(String channelName) {
        return channel(channelName).map(ChatChannel::memberNames).orElse(List.of());
    }

    public synchronized void clearChannels() {
        clearChildren();
    }
}
