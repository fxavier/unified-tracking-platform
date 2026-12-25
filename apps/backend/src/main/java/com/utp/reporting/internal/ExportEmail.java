package com.utp.reporting.internal;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

import com.utp.organization.IdentityProvider;
import com.utp.organization.Organizations;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Sends the links of an export to the organization's administrators when they cannot sign in to make it themselves. */
@Component
class ExportEmail {

    private final Organizations organizations;
    private final IdentityProvider identities;
    private final JavaMailSender mail;
    private final String from;
    private final String publicUrl;

    ExportEmail(Organizations organizations, IdentityProvider identities, JavaMailSender mail,
            @Value("${utp.mail-from}") String from, @Value("${utp.public-url}") String publicUrl) {
        this.organizations = organizations;
        this.identities = identities;
        this.mail = mail;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    List<IdentityProvider.Person> recipients() {
        var people = organizations.administrators().stream().flatMap(id -> identities.find(id).stream()).toList();
        if (people.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The organization has no administrator to send this to");
        }
        return people;
    }

    void send(IdentityProvider.Person person, String entity, Instant start, Instant end, ExportService.Link link) {
        var time = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(organizations.timeZone());
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(person.email());
        message.setSubject("Exportação de dados de localização");
        message.setText("""
                A equipa do UTP preparou esta exportação para responder a um pedido legal ou de privacidade, porque a \
                sua organização está suspensa.

                Veículo ou ativo: %s
                Período: %s a %s

                Descarregar: %sapi/v1%s

                A ligação foi criada só para si e funciona até %s, enquanto for administrador da organização. \
                Quem a tiver pode usá-la, por isso não a reencaminhe.
                """.formatted(entity, time.format(start), time.format(end), publicUrl, link.path(), time.format(link.expiresAt())));
        try {
            mail.send(message);
        } catch (MailException e) {
            // It may quote the address. If undoing the export fails too, Spring logs this before PrivateFailures sees it.
            var cause = e.getCause() == null ? "" : ", caused by " + e.getCause().getClass().getSimpleName();
            throw new IllegalStateException("The export was not sent: " + e.getClass().getSimpleName() + cause);
        }
    }
}
