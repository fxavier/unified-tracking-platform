package com.utp.integrations.internal;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Traccar's own API, on the private network. */
@Component
class TraccarClient {

    private final RestClient http;

    TraccarClient(@Value("${utp.traccar.url}") String url, @Value("${utp.traccar.token}") String token,
            @Value("${utp.traccar.timeout}") Duration timeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(url + "/api").requestFactory(factory)
                .defaultHeaders(headers -> {
                    headers.setBearerAuth(token);
                    headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                }).build();
    }

    /** @return Traccar's identifier for each tracker it knows. Asking for one by its own identifier finds nothing. */
    Map<String, Long> devices() {
        return Arrays.stream(http.get().uri("/devices?all=true").retrieve().body(TraccarMessage.Device[].class))
                .collect(Collectors.toMap(TraccarMessage.Device::uniqueId, TraccarMessage.Device::id));
    }

    void createDevice(String uniqueId) {
        http.post().uri("/devices").contentType(MediaType.APPLICATION_JSON).body(Map.of("name", uniqueId, "uniqueId", uniqueId))
                .retrieve().toBodilessEntity();
    }

    /** Both ends are included. */
    List<TraccarMessage.Position> positions(long device, Instant from, Instant to) {
        return List.of(http.get().uri("/positions?deviceId={device}&from={from}&to={to}", device, from, to)
                .retrieve().body(TraccarMessage.Position[].class));
    }

    void deletePosition(long id) {
        http.delete().uri("/positions/{id}", id).retrieve().toBodilessEntity();
    }

    /** Both ends are included. */
    void deletePositions(long device, Instant from, Instant to) {
        http.delete().uri("/positions?deviceId={device}&from={from}&to={to}", device, from, to).retrieve().toBodilessEntity();
    }
}
