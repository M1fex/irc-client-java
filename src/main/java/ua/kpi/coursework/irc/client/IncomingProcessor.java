package ua.kpi.coursework.irc.client;

import ua.kpi.coursework.irc.protocol.IrcMessage;

/**
 * Template Method для вхідних IRC-повідомлень. Спільний алгоритм відокремлює
 * службовий PING, текстові команди та числові відповіді; конкретні дії
 * визначає клієнт.
 */
public abstract class IncomingProcessor {

    public final void process(IrcMessage message) {
        if (message.command().equals("PING")) {
            handlePing(message);
            return;
        }
        if (isNumericReply(message.command())) {
            handleNumericReply(message);
        } else {
            handleTextCommand(message);
        }
    }

    protected abstract void handlePing(IrcMessage message);

    protected abstract void handleTextCommand(IrcMessage message);

    protected abstract void handleNumericReply(IrcMessage message);

    private static boolean isNumericReply(String command) {
        return command.length() == 3
                && command.chars().allMatch(character -> character >= '0' && character <= '9');
    }
}
