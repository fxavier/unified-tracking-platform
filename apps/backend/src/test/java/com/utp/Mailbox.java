package com.utp;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Keeps outgoing email instead of sending it. */
class Mailbox extends JavaMailSenderImpl {

    private final List<SimpleMailMessage> sent = new CopyOnWriteArrayList<>();
    final Set<String> refused = ConcurrentHashMap.newKeySet();

    @Override
    public void send(SimpleMailMessage... messages) {
        for (var message : messages) {
            if (refused.contains(message.getTo()[0])) {
                throw new MailSendException("refused " + message.getTo()[0]);
            }
            sent.add(message);
        }
    }

    List<SimpleMailMessage> to(String address) {
        return sent.stream().filter(message -> message.getTo()[0].equals(address)).toList();
    }
}
