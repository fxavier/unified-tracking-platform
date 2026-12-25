"""Simulates trackers and members against a running UTP, and proves that nothing was lost, duplicated or slow.

Everything goes the way of real use: trackers speak their own protocol to Traccar; people follow the links in their
emails, sign in through Keycloak and use the API of the web app. Routes and people are invented. Only counts and times
are shown, never places. How to use it and what was measured: docs/capacity.md
"""
import argparse, base64, collections, datetime, gzip, hashlib, hmac, html.parser, http.client, json, math, os, pathlib, random, re
import secrets, signal, ssl, struct, subprocess, sys, threading, time, urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent / "production/test"))
from tracker import connect, crc16, packet, send  # noqa: E402, F401

# The targets of specification §5. A missed one becomes a ticket; it is never changed here.
RECEIPT_TO_DASHBOARD = 10.0
DAY_OF_HISTORY = 0.5

TRACKER_PORT = 5027
# Of the local environment. In staging, a tunnel to the mailbox that the machine sends to.
MAILBOX = 8025
ZONE = "Zona"
# The western edge of the geofence, a meridian: which side a position is on needs no geometry.
GATE = 32.5
METRES_PER_DEGREE = 111_320 * math.cos(math.radians(25.9))
SPEED_KMH = 40
KINDS = {"GEOFENCE_ENTERED": "entrou em", "GEOFENCE_EXITED": "saiu de"}
MAPUTO = datetime.timezone(datetime.timedelta(hours=2))


class Refused(Exception):
    pass


# --- What may be simulated against ------------------------------------------------------------------------------------

Target = collections.namedtuple("Target", "origin scheme host port trackers")


def target(address):
    """Compares the whole address with what is allowed, so that nothing depends on how an odd one is read."""
    match = re.fullmatch(r"(http)://(localhost)(?::([1-9][0-9]{0,4}))?/?|(https)://(staging(?:\.[a-z0-9]+(?:-+[a-z0-9]+)*){2,})/?", address)
    if not match or int(match[3] or 80) > 65535:
        raise Refused(f"{address!r} is refused: the simulator fills an installation with invented data, so it accepts only "
                      "http://localhost[:port] and https://staging.<domain>")
    if match[1]:
        port = int(match[3] or 80)
        return Target("http://localhost" + (f":{port}" if port != 80 else ""), "http", "localhost", port, "localhost")
    return Target(f"https://{match[5]}", "https", match[5], 443, f"trackers.{match[5]}")


def confirm(place):
    """The name may lead to another installation, through a tunnel or a wrong domain record. The installation itself knows."""
    issuer = Browser(place).open("/auth/realms/utp/.well-known/openid-configuration").json()["issuer"]
    if issuer != f"{place.origin}/auth/realms/utp":
        raise Refused(f"{place.origin} is refused: the UTP that answers there says that it is {issuer.removesuffix('/auth/realms/utp')}")


# --- People -----------------------------------------------------------------------------------------------------------


class Failed(Exception):
    def __init__(self, what, status=None):
        super().__init__(what)
        self.status = status


class Answer(collections.namedtuple("Answer", "url body")):
    @property
    def text(self):
        """Unpacked only here, so that this does not count as time that UTP took."""
        return (gzip.decompress(self.body) if self.body.startswith(b"\x1f\x8b") else self.body).decode()

    def json(self):
        return json.loads(self.text)


class Form(html.parser.HTMLParser):
    """The first form of a page of Keycloak, and its links."""

    def __init__(self, page):
        super().__init__()
        self.action, self.fields, self.links = None, {}, []
        self.feed(page)

    def handle_starttag(self, tag, attributes):
        attributes = dict(attributes)
        if tag == "form" and self.action is None:
            self.action = attributes.get("action")
        elif tag == "input" and attributes.get("name"):
            self.fields.setdefault(attributes["name"], attributes.get("value") or "")
        elif tag == "a" and attributes.get("href"):
            self.links.append(attributes["href"])


def one_time_code(key):
    digest = hmac.digest(key, struct.pack(">Q", int(time.time()) // 30), "sha1")
    start = digest[-1] & 15
    return f"{(struct.unpack('>I', digest[start:start + 4])[0] & 0x7FFFFFFF) % 1_000_000:06}"


class Browser:
    """One person's. It keeps cookies and never leaves the target, also when an answer or an email points elsewhere."""

    def __init__(self, place):
        self.place, self.cookies, self.connection = place, {}, None

    def open(self, address, form=None, body=None, method=None, headers=None):
        """Follows redirects, except the one that brings the browser back to the web app with a code."""
        for _ in range(10):
            address = urllib.parse.urljoin(self.place.origin + "/", address)
            parts = urllib.parse.urlsplit(address)
            if f"{parts.scheme}://{parts.netloc}" != self.place.origin:
                raise Refused(f"{self.place.origin} points to {parts.scheme}://{parts.netloc}, which is not the target")
            if parts.path == "/" and "code" in urllib.parse.parse_qs(parts.query):
                return Answer(address, b"")
            path = parts.path + ("?" + parts.query if parts.query else "")
            status, location, content = self.request(method or ("GET" if form is None and body is None else "POST"), path, form, body, headers or {})
            if status in (301, 302, 303, 307) and location:
                address, form, body, method = urllib.parse.urljoin(address, location), None, None, None
                continue
            if status >= 400:
                raise Failed(f"{method or 'GET'} {describe(parts.path)} {status}", status)
            return Answer(address, content)
        raise Failed("too many redirects")

    def request(self, method, path, form, body, headers):
        headers = {"Accept-Encoding": "gzip", **headers}
        if self.cookies:
            headers["Cookie"] = "; ".join(f"{name}={value}" for name, value in self.cookies.items())
        if form is not None:
            body, headers["Content-Type"] = urllib.parse.urlencode(form), "application/x-www-form-urlencoded"
        elif body is not None:
            body, headers["Content-Type"] = json.dumps(body), "application/json"
        while True:
            reused = self.connection is not None
            if not reused:
                kind = http.client.HTTPSConnection if self.place.scheme == "https" else http.client.HTTPConnection
                self.connection = kind(self.place.host, self.place.port, timeout=30)
            try:
                self.connection.request(method, path, body, headers)
                response = self.connection.getresponse()
                content = response.read()
                break
            except (OSError, http.client.HTTPException) as e:
                self.connection.close()
                self.connection = None
                # As browsers do: the other side may have closed a connection that was idle.
                if reused and method == "GET" and isinstance(e, (http.client.RemoteDisconnected, ConnectionError)):
                    continue
                raise Failed(f"{method} {describe(path)} {type(e).__name__}") from None
        for cookie in response.headers.get_all("Set-Cookie") or []:
            name, _, value = cookie.split(";")[0].partition("=")
            self.cookies[name.strip()] = value
        return response.status, response.headers.get("Location"), content


def describe(path):
    """For messages: without what follows the question mark, which may be a key, and without identifiers."""
    return re.sub(r"[0-9a-f]{8}-[0-9a-f-]{27}", "{id}", path.split("?")[0]).removeprefix("/api/v1")


class Person:
    def __init__(self, place, email, password=None, one_time_key=None):
        self.browser = Browser(place)
        self.email, self.password, self.one_time_key = email, password or secrets.token_urlsafe(16), one_time_key
        self.organization = self.tokens = None
        self.used = 0

    def next_code(self):
        """Keycloak accepts each only once, so this may wait for the next one."""
        time.sleep(max(0, (self.used + 1) * 30 - time.time()))
        self.used = int(time.time()) // 30
        return one_time_code(self.one_time_key)

    def fill_in(self, page):
        """Answers Keycloak's questions until it has none left."""
        for _ in range(8):
            form = Form(page.text)
            if page.body == b"" or form.action is None:
                return page
            fields = form.fields
            if "username" in fields or "password" in fields:
                fields |= {"username": self.email, "password": self.password}
            elif "password-new" in fields:
                fields |= {"password-new": self.password, "password-confirm": self.password}
            elif "totpSecret" in fields:
                self.one_time_key = fields["totpSecret"].encode()
                fields |= {"totp": self.next_code(), "userLabel": "simulator"}
            elif "otp" in fields and self.one_time_key:
                fields["otp"] = self.next_code()
            else:
                break
            page = self.browser.open(form.action, form=fields)
        raise Failed(f"Keycloak did not accept the sign-in of {self.email}")

    def sign_in(self):
        verifier = secrets.token_urlsafe(48)
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
        back = self.browser.place.origin + "/"
        page = self.fill_in(self.browser.open("/auth/realms/utp/protocol/openid-connect/auth?" + urllib.parse.urlencode({
            "client_id": "utp-web", "response_type": "code", "redirect_uri": back, "scope": "openid profile email organization:*",
            "code_challenge_method": "S256", "code_challenge": challenge})))
        code = urllib.parse.parse_qs(urllib.parse.urlsplit(page.url).query).get("code")
        if not code:
            raise Failed(f"Keycloak did not accept the sign-in of {self.email}")
        self.get_tokens(grant_type="authorization_code", redirect_uri=back, code_verifier=verifier, code=code[0])

    def get_tokens(self, **form):
        self.tokens = self.browser.open("/auth/realms/utp/protocol/openid-connect/token", form={"client_id": "utp-web", **form}).json()
        self.renew_at = time.monotonic() + self.tokens["expires_in"] - 60

    def api(self, path, body=None, method=None):
        if time.monotonic() > self.renew_at:
            try:
                self.get_tokens(grant_type="refresh_token", refresh_token=self.tokens["refresh_token"])
            except Failed as e:
                if e.status != 400:
                    raise
                self.sign_in()  # Keycloak has forgotten the session.
        headers = {"Authorization": "Bearer " + self.tokens["access_token"]}
        if self.organization:
            headers["X-Organization-Id"] = self.organization
        return self.browser.open("/api/v1" + path, body=body, method=method, headers=headers)

    def join(self, mailbox):
        """Follows the link in the invitation, as a person without an account does."""
        link = mailbox.link_for(self.email)
        page = self.browser.open(link)
        form = Form(page.text)
        if form.action is None:
            page = self.browser.open(next(href for href in form.links if "/login-actions/" in href))
        page = self.fill_in(page)
        # Where the link ends is for this page's button: the web app, with the invitation.
        web = next((href for href in [page.url, *Form(page.text).links] if "invitation=" in href), None)
        if not web:
            raise Failed("the invitation does not end in the web app")
        invitation = {name: value[0] for name, value in urllib.parse.parse_qs(urllib.parse.urlsplit(web).query).items()}
        self.sign_in()
        self.api(f"/invitations/{invitation['invitation']}", body={"key": invitation["key"]})
        self.organization = invitation["invitation"]


class Mailbox:
    """Mailpit, where every email of this environment ends."""

    def __init__(self, run_id):
        self.browser = Browser(Target(f"http://localhost:{MAILBOX}", "http", "localhost", MAILBOX, None))
        self.run_id, self.seen, self.alerts = run_id, set(), []

    def messages(self, query):
        return self.browser.open("/api/v1/search?" + urllib.parse.urlencode({"query": query, "limit": 500})).json()["messages"]

    def text(self, message):
        return self.browser.open(f"/api/v1/message/{message['ID']}").json()["Text"]

    def link_for(self, email):
        for _ in range(30):
            found = self.messages(f'to:"{email}"')
            if found:
                return re.search(r"https?://\S+/login-actions/action-token\?\S+", self.text(found[0]))[0]
            time.sleep(1)
        raise Failed("no invitation arrived in the mailbox")

    def collect(self):
        """Often, because Mailpit keeps only the newest 500."""
        for message in self.messages(f'to:"{self.run_id}" subject:"Alerta:"'):
            if message["ID"] not in self.seen:
                line = self.text(message).splitlines()[0]
                self.alerts += [(to["Address"], line) for to in message["To"]]
                self.seen.add(message["ID"])


# --- Trackers ---------------------------------------------------------------------------------------------------------


def place_at(number, crosses, seconds):
    """Back and forth on a line of 2 km. Those that cross have the gate in the middle, the others stay 5 km west of it."""
    length, speed = 2000, SPEED_KMH / 3.6
    distance = (seconds * speed + number * 137) % (2 * length)
    east = (distance if distance < length else 2 * length - distance) - length / 2 - (0 if crosses else 5000)
    return round(-25.9 + number * 0.0002, 7), round(GATE + (east + 3) / METRES_PER_DEGREE, 7)


class Tracker:
    """Like a real one, it keeps what Traccar has not confirmed and sends it again."""

    def __init__(self, place, context, run, number, imei, crosses):
        self.place, self.context, self.run, self.number, self.imei, self.crosses = place, context, run, number, imei, crosses
        self.connection, self.waiting, self.entity, self.source = None, [], None, None

    def record(self, second):
        latitude, longitude = place_at(self.number, self.crosses, second)
        self.waiting.append((second * 1000, latitude, longitude, SPEED_KMH))
        self.run.recorded[self.entity].append((second * 1000, latitude, longitude))

    def deliver(self):
        if not self.connection:
            self.connection = connect(self.place.trackers, TRACKER_PORT, self.imei, self.context, self.place.trackers)
        try:
            while self.waiting:
                some = self.waiting[:50]
                send(self.connection, some)
                del self.waiting[:len(some)]
        except OSError:
            self.connection.close()
            self.connection = None
            raise

    def try_to_deliver(self):
        try:
            self.deliver()
        except OSError as e:
            self.run.failed(f"tracker {type(e).__name__}")

    def report(self, start, end, every):
        at = start + self.number * every / self.run.trackers
        while at < end:
            time.sleep(max(0, at - time.time()))
            self.record(int(at))
            self.try_to_deliver()
            at += every


# --- The verdict ------------------------------------------------------------------------------------------------------


class Run:
    """What was sent, what UTP has, and how long things took. Moments are in seconds, and in milliseconds in positions."""

    def __init__(self, emailed=(), outage=False):
        self.emailed, self.outage = list(emailed), outage
        self.trackers = 0
        self.names = {}  # of entities
        self.recorded = collections.defaultdict(list)  # entity: (milliseconds, latitude, longitude)
        self.stored = {}
        self.alerts = []  # (entity, type, milliseconds)
        self.mails = []  # (address, first line)
        self.arrivals = []  # (when, seconds from Traccar's receipt until any member could see it)
        self.dashboards = []  # the same until each member's map showed it, which asks every 5 seconds
        self.histories = []  # (when, seconds)
        self.failures = []  # (when, what)

    def failed(self, what):
        self.failures.append((time.time(), what))

    def outage_window(self):
        """From just before the first failure until 30 seconds after the last one that has no quiet minute before it."""
        moments = sorted(at for at, _ in self.failures)
        if not self.outage or not moments:
            return math.inf, -math.inf
        last = moments[0]
        for moment in moments:
            if moment - last > 60:
                break
            last = moment
        return moments[0] - 10, last + 30

    def outside(self, measured):
        start, end = self.outage_window()
        return [seconds for at, seconds in measured if at < start or at - seconds > end]


def percentile(values, share=95):
    return sorted(values)[math.ceil(len(values) * share / 100) - 1]


def crossings(track):
    """FR-005: an entity has crossed once two positions in a row are on the other side, at the moment of the first."""
    found, inside, since = [], None, None
    for at, _, longitude in sorted(track):
        now = longitude >= GATE
        if inside is None:
            inside = now
        elif now == inside:
            since = None
        elif since is None:
            since = at
        else:
            found.append(("GEOFENCE_ENTERED" if now else "GEOFENCE_EXITED", since))
            inside, since = now, None
    return found


def missing_positions(run, entity):
    return collections.Counter(run.recorded[entity]) - collections.Counter(run.stored.get(entity, []))


def email_differences(run):
    """@return (too many, missing), comparing with one email for each alert and each member who wants them"""
    wanted = collections.Counter()
    for entity, kind, at in set(run.alerts):
        when = datetime.datetime.fromtimestamp(at // 1000, MAPUTO).strftime("%d/%m/%Y às %H:%M")
        for address in run.emailed:
            wanted[address, f"{run.names.get(entity)} {KINDS.get(kind, kind)} {ZONE} em {when}."] += 1
    sent = collections.Counter(run.mails)
    return (sent - wanted).total(), (wanted - sent).total()


def problems(run):
    found = []
    start, end = run.outage_window()

    sent = sum(map(len, run.recorded.values()))
    missing = sum(missing_positions(run, entity).total() for entity in run.recorded)
    extra = sum((collections.Counter(track) - collections.Counter(run.recorded.get(entity, []))).total() for entity, track in run.stored.items())
    if missing:
        found.append(f"{missing} of {sent} positions are missing")
    if extra:
        found.append(f"{extra} stored positions are duplicated or were never sent")

    # What crossed during an outage may be noticed late or not at all, because old positions raise no alerts.
    def certain(at):
        return not start - 20 <= at / 1000 <= end + 30

    expected = {(entity, *crossing) for entity, track in run.recorded.items() for crossing in crossings(track)}
    duplicated, previous = 0, {}
    for entity, kind, at in sorted(run.alerts, key=lambda alert: alert[2]):
        if kind in KINDS:
            duplicated += previous.get(entity) == kind
            previous[entity] = kind
    if duplicated:
        found.append(f"{duplicated} alerts are duplicated")
    lost = [alert for alert in expected - set(run.alerts) if certain(alert[2])]
    if lost:
        found.append(f"{len(lost)} expected alerts are missing")
    strange = [alert for alert in set(run.alerts) - expected if alert[1] not in KINDS or certain(alert[2])]
    if strange:
        found.append(f"{len(strange)} alerts were not expected: {', '.join(sorted({kind for _, kind, _ in strange}))}")
    too_many, too_few = email_differences(run)
    if too_many:
        found.append(f"{too_many} emails are duplicated or were not expected")
    if too_few:
        found.append(f"{too_few} emails are missing")

    for what, measured, limit, unit in (("for a position to reach the API", run.arrivals, RECEIPT_TO_DASHBOARD, "s"),
                                        ("for a position to reach the map", run.dashboards, RECEIPT_TO_DASHBOARD, "s"),
                                        ("for a 24-hour history", run.histories, DAY_OF_HISTORY, "ms")):
        judged = run.outside(measured)
        if not judged:
            found.append(f"nothing was measured {what}")
        elif percentile(judged) >= limit:
            shown = (f"{percentile(judged):.1f} s", f"{limit:.0f} s") if unit == "s" else (f"{percentile(judged) * 1000:.0f} ms", f"{limit * 1000:.0f} ms")
            found.append(f"95th percentile {what}: {shown[0]}, target under {shown[1]}")

    unexplained = [what for at, what in run.failures if not start <= at <= end]
    if unexplained:
        kinds = ", ".join(sorted(set(unexplained))[:5])
        found.append(f"{len(unexplained)} requests or deliveries failed: {kinds}")
    if run.outage and end < start:
        found.append("no outage was noticed")
    elif run.outage and not any(at - seconds > end for at, seconds in run.arrivals):
        found.append("nothing was measured after the outage: UTP did not recover during the run")
    return found


# --- The simulation ---------------------------------------------------------------------------------------------------


def say(text):
    print(time.strftime("%H:%M:%S"), text, flush=True)


def together(work, items):
    """Runs the work for all of them at once, and fails if one did."""
    errors = []

    def attempt(item):
        try:
            work(item)
        except Exception as e:
            errors.append(e)
    threads = [threading.Thread(target=attempt, args=(item,), daemon=True) for item in items]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    if errors:
        raise errors[0]


def instant(seconds):
    return datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def milliseconds(text):
    return round(datetime.datetime.fromisoformat(text).timestamp() * 1000)


def track_of(person, entity, start, end):
    positions = person.api(f"/tracking/entities/{entity}/history?" + urllib.parse.urlencode(
        {"from": instant(start), "to": instant(end), "purpose": "OPERATIONS"})).json()
    return [(milliseconds(p["recordedAt"]), round(p["latitude"], 7), round(p["longitude"], 7)) for p in positions]


def use(member, run, first_seen, lock, day_entities, stop):
    """What a person with the web app open does: the map every 5 seconds, a history or its trips every 30."""
    shown = {}
    next_map = time.monotonic() + random.uniform(0, 5)
    next_history = time.monotonic() + random.uniform(0, 30)
    asks_trips = False
    opened = False
    while not stop.is_set():
        wait = min(next_map, next_history) - time.monotonic()
        if wait > 0:
            stop.wait(wait)
            continue
        try:
            if next_map <= next_history:
                next_map += 5
                if not opened:
                    member.api("/entities")
                    opened = True
                latest = member.api("/tracking/latest").json()
                seen, now = time.time(), milliseconds(latest["now"])
                for position in latest["positions"]:
                    entity, at = position["entityId"], position["recordedAt"]
                    # Not the first answer, which shows positions that arrived before the member looked.
                    if shown.get(entity, at) != at:
                        waited = (now - milliseconds(position["lastReportedAt"])) / 1000
                        run.dashboards.append((seen, waited))
                        with lock:
                            if (entity, at) not in first_seen:
                                first_seen.add((entity, at))
                                run.arrivals.append((seen, waited))
                    shown[entity] = at
            else:
                next_history += 30
                now = time.time()
                query = urllib.parse.urlencode({"from": instant(now - 86400), "to": instant(now + 60), "purpose": "OPERATIONS"})
                entity = random.choice(day_entities)
                if asks_trips:
                    member.api(f"/reports/trips?entityId={entity}&{query}")
                else:
                    before = time.monotonic()
                    member.api(f"/tracking/entities/{entity}/history?{query}")
                    run.histories.append((time.time(), time.monotonic() - before))
                asks_trips = not asks_trips
        except Failed as e:
            run.failed(str(e))
        # Someone who waited long for an answer does not then ask several times at once.
        next_map, next_history = max(next_map, time.monotonic()), max(next_history, time.monotonic())


def interrupt(services, after, duration):
    """Stops services of the local environment and starts them again."""
    def compose(*command):
        subprocess.run(["docker", "compose", "-p", "utp", *command, *services], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(after)
    say(f"stopping {' and '.join(services)}")
    compose("stop")
    try:
        time.sleep(duration)
    finally:
        compose("start")
        say(f"started {' and '.join(services)} again")


def all_alerts(person):
    found, cursor = [], None
    while True:
        page = person.api("/alerts" + (f"?cursor={cursor}" if cursor else "")).json()
        found += [(alert["entityId"], alert["type"], milliseconds(alert["occurredAt"])) for alert in page["items"]]
        cursor = page["next"]
        if not cursor:
            return found


def patiently(work):
    """For setting up and checking, which are not what is measured."""
    for attempt in range(10):
        try:
            return work()
        except Failed as e:
            if attempt == 9 or e.status and e.status < 500:
                raise
            time.sleep(3)


def prepare(place, options, run, run_id, context, mailbox):
    """@return the administrator, the members and the trackers of a new organization"""
    staff = Person(place, options.platform_email, options.platform_password, options.platform_key)
    staff.sign_in()
    admin = Person(place, f"{run_id}-admin@utp.example")
    staff.api("/platform/organizations", {"name": f"Simulation {run_id}", "timeZone": "Africa/Maputo", "administrator":
              {"email": admin.email, "firstName": "Simulated", "lastName": "Administrator"}})
    admin.join(mailbox)
    members = [Person(place, f"{run_id}-{i:02}@utp.example") for i in range(options.members)]
    for i, member in enumerate(members):
        admin.api("/members", {"email": member.email, "firstName": "Simulated", "lastName": "Member", "role": "MANAGER", "allEntities": True})
        member.join(mailbox)
        member.api("/my-settings", {"alertEmails": i < 2}, method="PUT")
    admin.api("/my-settings", {"alertEmails": False}, method="PUT")
    run.emailed = [member.email for member in members[:2]]
    say(f"{len(members)} members have joined organization {run_id}")

    trackers = []
    for i in range(options.trackers):
        # The first digits belong to no manufacturer.
        tracker = Tracker(place, context, run, i, f"00{run_id[4:]}{i:03}", crosses=i < options.trackers // 10 + 1)
        tracker.entity = admin.api("/entities", {"name": f"Sim {i:03}", "vehicle": {"plate": f"SIM {i:03}"}}).json()["id"]
        tracker.source = admin.api("/sources", {"externalId": tracker.imei, "model": "Simulated"}).json()["id"]
        run.names[tracker.entity] = f"Sim {i:03}"
        trackers.append(tracker)
    west, east, south, north = GATE, GATE + 0.05, -25.95, -25.85
    admin.api("/geofences", {"name": ZONE, "active": True, "alertOnEntry": True, "alertOnExit": True, "entityIds": list(run.names),
              "polygon": [{"latitude": y, "longitude": x} for x, y in ((west, south), (east, south), (east, north), (west, north))]})
    return admin, members, trackers


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("target", nargs="?", default="http://localhost:8080", help="http://localhost[:port] or https://staging.<domain>")
    parser.add_argument("--trackers", type=int, default=100, help="at most 999")
    parser.add_argument("--members", type=int, default=20)
    parser.add_argument("--every", type=int, default=10, help="seconds between two positions of a tracker")
    parser.add_argument("--minutes", type=float, default=10, help="length of the measurement")
    parser.add_argument("--day-histories", type=int, default=2, help="how many trackers first deliver the 24 hours before, for the history")
    parser.add_argument("--outage", metavar="SERVICES", help="services to stop meanwhile, such as backend or traccar,backend; by-hand when you do it")
    parser.add_argument("--after", type=float, default=60, help="seconds until the services stop")
    parser.add_argument("--for", type=float, default=180, dest="duration", help="seconds until they start again")
    parser.add_argument("--authority", help="authority.pem of the trackers' certificate, for staging")
    parser.add_argument("--platform-email", default="platform@utp.local")
    options = parser.parse_args(arguments)
    try:
        place = target(options.target)
        local = place.scheme == "http"
        if options.outage and options.outage != "by-hand" and not local:
            raise Refused("services are stopped only on this computer. Use --outage by-hand and stop them yourself")
        services = [] if options.outage in (None, "by-hand") else options.outage.split(",")
        if not set(services) <= {"backend", "traccar", "db", "keycloak"}:
            raise Refused("only backend, traccar, db and keycloak can be stopped")
        if not (1 <= options.trackers <= 999 and options.members >= 2 and options.every >= 1 and 1 <= options.day_histories <= options.trackers - options.trackers // 10 - 1):
            raise Refused("needs 1 to 999 trackers, 2 members, and between 1 day history and one for each tracker that does not cross the geofence")
        if services and options.after + options.duration + 60 >= options.minutes * 60:
            raise Refused("the run must go on for more than a minute after the services start again")
        if not local and not options.authority:
            raise Refused("staging needs --authority, because its trackers use encryption")
        # Of the local environment, unless the environment has others. Not options, which other users of the computer can read.
        options.platform_password = os.environ.get("UTP_SIMULATOR_PASSWORD") or ("platform" if local else None)
        if not options.platform_password:
            raise Refused("staging needs UTP_SIMULATOR_PASSWORD, and UTP_SIMULATOR_TOTP_KEY with the key of the second factor")
        key = os.environ.get("UTP_SIMULATOR_TOTP_KEY", "").replace(" ", "").upper()
        options.platform_key = base64.b32decode(key + "=" * (-len(key) % 8)) if key else None
        context = None if local else ssl.create_default_context(cafile=options.authority)
        patiently(lambda: confirm(place))
        return simulate(place, options, services, context)
    except (Refused, ValueError) as e:
        parser.error(str(e))
    except (Failed, OSError) as e:
        print(f"FAILED: could not finish: {e}", file=sys.stderr)
        return 1


def simulate(place, options, services, context):
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("stopped"))  # Still through "finally" below.
    run_id = f"sim-{int(time.time())}"
    run = Run(outage=bool(options.outage))
    run.trackers = options.trackers
    mailbox = Mailbox(run_id)
    mailbox.messages("to:nobody")  # Fails now rather than after the first invitation.
    say(f"preparing organization {run_id}")
    admin, members, trackers = prepare(place, options, run, run_id, context, mailbox)
    try:
        return measure(options, services, run, admin, members, trackers, mailbox)
    finally:
        # Otherwise they would raise an offline alert each, hours later.
        for tracker in trackers:
            patiently(lambda: admin.api(f"/sources/{tracker.source}/revoke", method="POST"))


def measure(options, services, run, admin, members, trackers, mailbox):
    began = int(time.time())
    beginning = began - 25 * 3600
    of_day = trackers[-options.day_histories:]
    for tracker in trackers:
        admin.api(f"/sources/{tracker.source}/assignments", {"entityId": tracker.entity, "from": instant(beginning)})

    def until_accepted(tracker):
        for attempt in range(60):
            try:
                return tracker.deliver()
            except OSError:
                if attempt == 59:
                    raise
                time.sleep(3)
    together(until_accepted, trackers)
    say(f"Traccar accepts all {len(trackers)} trackers")

    def check_positions():
        """@return how many are missing. Asks only about those that were incomplete."""
        for tracker in trackers:
            if tracker.entity not in run.stored or missing_positions(run, tracker.entity):
                run.stored[tracker.entity] = patiently(lambda: track_of(admin, tracker.entity, beginning, time.time() + 60))
        return sum(missing_positions(run, tracker.entity).total() for tracker in trackers)

    # A whole day at the same interval. Traccar forwards all that it receives at once, so each part waits for the one before,
    # except its last position. Traccar holds each for 3 seconds in case an older one follows.
    def deliver_day():
        length = 300 // len(of_day) * options.every
        for part in range(began - 86400, began, length):
            seconds = range(part, min(part + length, began), options.every)
            for tracker in of_day:
                for second in seconds:
                    tracker.record(second)
                tracker.deliver()
            for _ in range(600):
                latest = {p["entityId"]: milliseconds(p["recordedAt"]) for p in patiently(lambda: admin.api("/tracking/latest").json())["positions"]}
                if all(latest.get(tracker.entity, 0) > (seconds[-1] - 2 * options.every) * 1000 for tracker in of_day):
                    break
                time.sleep(0.1)
    if of_day:
        before = time.monotonic()
        deliver_day()
        for _ in range(120):
            if check_positions() == 0:
                break
            time.sleep(10)
        else:
            raise Failed("the day before the measurement did not arrive")
        say(f"{len(of_day)} trackers have delivered 24 hours of positions, in {time.monotonic() - before:.0f} s")

    start = math.ceil(time.time()) + 1
    end = start + options.minutes * 60
    stop = threading.Event()
    first_seen, lock = set(), threading.Lock()
    threads = [threading.Thread(target=tracker.report, args=(start, end, options.every), daemon=True) for tracker in trackers]
    threads += [threading.Thread(target=use, args=(member, run, first_seen, lock, [t.entity for t in of_day], stop), daemon=True) for member in members]
    if services:
        threads.append(threading.Thread(target=interrupt, args=(services, options.after, options.duration)))
    say(f"{len(trackers)} trackers report every {options.every} s and {len(members)} members look, for {options.minutes:g} minutes")
    for thread in threads:
        thread.start()
    sent_before = sum(map(len, run.recorded.values()))
    while time.time() < end:
        time.sleep(min(20, max(0, end - time.time())))
        patiently(mailbox.collect)
    stop.set()
    for thread in threads:
        thread.join()
    sent = sum(map(len, run.recorded.values()))

    say("no more positions. Waiting until all are stored")
    for tracker in trackers:
        for _ in range(20):
            if not tracker.waiting:
                break
            tracker.try_to_deliver()
            time.sleep(0 if not tracker.waiting else 3)
    # Reconciliation runs every 10 minutes, and must have run after an outage before duplicates can be excluded.
    # Without one, a minute and a half covers the events and emails that are handed over again.
    quiet = max(time.time() + 90, run.outage_window()[1] + 660)
    give_up = quiet + 900
    complete_at = None
    while True:
        missing = check_positions()
        if missing == 0 and complete_at is None:
            complete_at = time.time()
            say("every position is stored")
        run.alerts = patiently(lambda: all_alerts(admin))
        patiently(mailbox.collect)
        run.mails = mailbox.alerts
        if time.time() > quiet and (missing == 0 and email_differences(run)[1] == 0 or time.time() > give_up):
            break
        time.sleep(10)
    # Once more all of them, because what is duplicated may have come after the first look.
    run.stored = {}
    check_positions()
    report(run, sent, sent - sent_before, options, complete_at)
    found = problems(run)
    for problem in found:
        print("FAILED:", problem)
    print("PASSED" if not found else "NOT PASSED")
    return 1 if found else 0


def report(run, sent, live, options, complete_at):
    start, end = run.outage_window()
    print(f"positions   {sent} recorded, {sum(map(len, run.stored.values()))} stored; {live} during the measurement, {live / options.minutes / 60:.1f} per second")
    print(f"alerts      {len(run.alerts)}, and {len(run.mails)} emails to {len(run.emailed)} members")
    for name, measured in (("to the API", run.arrivals), ("to the map", run.dashboards), ("24 h history", run.histories)):
        judged = run.outside(measured)
        if judged:
            print(f"{name:14}p50 {percentile(judged, 50):.3f} s, p95 {percentile(judged):.3f} s, slowest {max(judged):.3f} s, of {len(judged)}"
                  + (f" ({len(measured) - len(judged)} during the outage not judged)" if len(judged) < len(measured) else ""))
    if run.outage and end > start:
        print(f"outage      noticed for {end - start - 40:.0f} s; {len(run.failures)} requests or deliveries failed"
              + (f"; everything was stored at most {complete_at - end + 30:.0f} s after it" if complete_at else ""))


if __name__ == "__main__":
    sys.exit(main())
