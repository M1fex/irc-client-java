package ua.kpi.coursework.irc.client;

import java.util.LinkedHashSet;
import java.util.Set;

final class ChannelInfoRequest {
    private final String channel;
    private boolean topicReceived;
    private String topic;
    private boolean namesReceived;
    private final Set<String> members = new LinkedHashSet<>();
    private boolean listReceived;
    private Integer memberCount;

    ChannelInfoRequest(String channel) {
        this.channel = channel;
    }

    boolean matchesChannel(String otherChannel) {
        return otherChannel != null && channel.equalsIgnoreCase(otherChannel);
    }

    void setNoTopic() {
        topicReceived = true;
        topic = null;
    }

    void setTopic(String topic) {
        topicReceived = true;
        this.topic = topic;
    }

    void addMembers(String namesList) {
        if (namesList == null || namesList.isBlank()) {
            return;
        }
        for (String name : namesList.strip().split("\\s+")) {
            if (!name.isEmpty()) {
                members.add(name);
            }
        }
    }

    void markNamesComplete() {
        namesReceived = true;
    }

    void setMemberCount(int count) {
        memberCount = count;
    }

    void markListComplete() {
        listReceived = true;
    }

    boolean isComplete() {
        return topicReceived && namesReceived && listReceived;
    }

    String formatSummary() {
        String topicText;
        if (!topicReceived) {
            topicText = "недоступно";
        } else if (topic == null || topic.isBlank()) {
            topicText = "не встановлено";
        } else {
            topicText = topic;
        }

        String membersText;
        if (!namesReceived) {
            membersText = "недоступно";
        } else if (members.isEmpty()) {
            membersText = "немає";
        } else {
            membersText = String.join(", ", members);
        }

        String countText = (listReceived && memberCount != null)
                ? String.valueOf(memberCount)
                : "недоступно";

        return "Інформація про " + channel + ": тема — " + topicText
                + "; учасники — " + membersText
                + "; кількість — " + countText + ".";
    }
}