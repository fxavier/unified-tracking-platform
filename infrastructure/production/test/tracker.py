"""Sends one position the way a Teltonika FMC130 does, over TLS: Codec 8, one record.

tracker.py HOST PORT CA_FILE IMEI LATITUDE LONGITUDE [plain]
"""
import socket, ssl, struct, sys, time

host, port, ca, imei, latitude, longitude, *plain = sys.argv[1:]


def crc16(data):
    crc = 0
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ 0xA001 if crc & 1 else crc >> 1
    return crc


now = int(time.time())
record = struct.pack(">QB", now * 1000, 1)
record += struct.pack(">iiHHBH", round(float(longitude) * 1e7), round(float(latitude) * 1e7), 47, 90, 11, 36)
# One input or output of one byte: 239 is the ignition, and it is on.
record += struct.pack(">BB", 0, 1) + struct.pack(">BBB", 1, 239, 1) + bytes(3)
data = bytes([8, 1]) + record + bytes([1])
packet = struct.pack(">II", 0, len(data)) + data + struct.pack(">I", crc16(data))

connection = socket.create_connection((host, int(port)), timeout=10)
if not plain:
    context = ssl.create_default_context(cafile=ca)
    connection = context.wrap_socket(connection, server_hostname="tracker.test")
connection.sendall(struct.pack(">H", len(imei)) + imei.encode())
answer = connection.recv(1)
if answer != b"\x01":
    sys.exit(f"the tracker was refused: {answer!r}")
connection.sendall(packet)
accepted = struct.unpack(">I", connection.recv(4))[0]
if accepted != 1:
    sys.exit(f"{accepted} records accepted")
print(now)
