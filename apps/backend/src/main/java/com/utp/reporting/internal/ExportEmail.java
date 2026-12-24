package com.utp.reporting.internal;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

import com.utp.organization.IdentityProvider;
import com.utp.organization.Organizations;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Sends an export's link to the organization's administrators when they cannot sign in to make it themselves. */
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

    void send(String entity, Instant start, Instant end, ExportService.Link link) {
        var addresses = organizations.administrators().stream().flatMap(id -> identities.find(id).stream())
                .map(IdentityProvider.Person::email).toArray(String[]::new);
        if (addresses.length == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The organization has no administrator to send this to");
        }
        var time = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(organizations.timeZone());
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(addresses);
        message.setSubject("Exportação de dados de localização");
        message.setText("""
                A equipa do UTP preparou esta exportação para responder a um pedido legal ou de privacidade, porque a \
                sua organização está suspensa.

                Veículo ou ativo: %s
                Período: %s a %s

                Descarregar: %sapi/v1%s

                A ligação funciona até %s, para quem a tiver. Não a reencaminhe.
                """.formatted(entity, time.format(start), time.format(end), publicUrl, link.path(), time.format(link.expiresAt())));
        mail.send(message);
    }
}
