package com.utp;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Keeps outgoing email instead of sending it. */
class Mailbox extends JavaMailSenderImpl {

    private final List<SimpleMailMessage> sent = new CopyOnWriteArrayList<>();
    final Set<String> refused = ConcurrentHashMap.newKeySet();
    /** Happens just before an email is refused. */
    volatile Runnable beforeRefusal = () -> { };
    private final AtomicReference<Consumer<String>> afterNext = new AtomicReference<>();

    @Override
    public void send(SimpleMailMessage... messages) {
        for (var message : messages) {
            if (refused.contains(message.getTo()[0])) {
                beforeRefusal.run();
                throw new MailSendException("refused " + message.getTo()[0]);
            }
            sent.add(message);
            var next = afterNext.getAndSet(null);
            if (next != null) {
                next.accept(message.getTo()[0]);
            }
        }
    }

    /** Does something, once, right after the next email has gone. It receives the address. */
    void afterNext(Consumer<String> action) {
        afterNext.set(action);
    }

    List<SimpleMailMessage> to(String address) {
        return sent.stream().filter(message -> message.getTo()[0].equals(address)).toList();
    }
}
