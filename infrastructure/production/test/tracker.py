"""Speaks to Traccar the way a Teltonika FMC130 does: Codec 8. As a command it sends one position over TLS.

tracker.py HOST PORT CA_FILE IMEI LATITUDE LONGITUDE [plain]
"""
import socket, ssl, struct, sys, time


def crc16(data):
    crc = 0
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ 0xA001 if crc & 1 else crc >> 1
    return crc


def packet(records):
    """At most 255 records of (milliseconds, latitude, longitude, km/h)."""
    data = bytes([8, len(records)])
    for milliseconds, latitude, longitude, speed in records:
        data += struct.pack(">QB", milliseconds, 1)
        data += struct.pack(">iiHHBH", round(longitude * 1e7), round(latitude * 1e7), 47, 90, 11, speed)
        # One input or output of one byte: 239 is the ignition, and it is on.
        data += struct.pack(">BB", 0, 1) + struct.pack(">BBB", 1, 239, 1) + bytes(3)
    data += bytes([len(records)])
    return struct.pack(">II", 0, len(data)) + data + struct.pack(">I", crc16(data))


def connect(host, port, imei, context=None, name=None):
    """With a context the connection is encrypted, and the certificate must be for `name`."""
    connection = socket.create_connection((host, port), timeout=10)
    try:
        if context:
            connection = context.wrap_socket(connection, server_hostname=name)
        connection.sendall(struct.pack(">H", len(imei)) + imei.encode())
        answer = connection.recv(1)
        if answer != b"\x01":
            raise ConnectionRefusedError(f"the tracker was refused: {answer!r}")
        return connection
    except BaseException:
        connection.close()
        raise


def send(connection, records):
    """Returns once Traccar has confirmed them all."""
    connection.sendall(packet(records))
    answer = b""
    while len(answer) < 4:
        part = connection.recv(4 - len(answer))
        if not part:
            raise ConnectionResetError("no confirmation")
        answer += part
    accepted = struct.unpack(">I", answer)[0]
    if accepted != len(records):
        raise ConnectionError(f"{accepted} records accepted")


if __name__ == "__main__":
    host, port, ca, imei, latitude, longitude, *plain = sys.argv[1:]
    now = int(time.time())
    context = None if plain else ssl.create_default_context(cafile=ca)
    send(connect(host, int(port), imei, context, "tracker.test"), [(now * 1000, float(latitude), float(longitude), 36)])
    print(now)
