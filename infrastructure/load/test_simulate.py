"""What the simulator refuses and when it fails. Needs nothing running: python3 -m unittest discover infrastructure/load"""
import contextlib, http.server, io, itertools, json, struct, threading, time, unittest, unittest.mock

import simulate
from simulate import Refused, Run


class Targets(unittest.TestCase):
    def test_accepts_only_this_computer_and_staging(self):
        self.assertEqual(simulate.target("http://localhost:8080").trackers, "localhost")
        self.assertEqual(simulate.target("http://localhost:8080/").origin, "http://localhost:8080")
        staging = simulate.target("https://staging.example.com")
        self.assertEqual((staging.origin, staging.trackers), ("https://staging.example.com", "trackers.staging.example.com"))

    def test_refuses_everything_else_and_says_why(self):
        for address in """
                https://example.com https://utp.example.com https://www.staging.example.com https://xstaging.example.com
                https://staging-example.com https://staging https://staging. https://staging.com https://staging..example.com https://staging.example.com.
                http://localhost.example.com http://localhost.:8080 http://127.0.0.1:8080 http://[::1]:8080 http://10.0.0.1
                http://localhost@example.com http://localhost:8080@example.com https://staging.example.com@example.com
                https://user:secret@staging.example.com https://example.com/https://staging.example.com
                https://example.com#staging.example.com https://example.com?staging.example.com https://example.com\\@localhost
                https://staging.example.com\\.example.org https://staging.example.com%2eexample.org https://ѕtaging.example.com
                https://staging.example.com:8443 https://staging.example.com/other http://staging.example.com
                ftp://localhost localhost:8080 staging.example.com http://localhost:0x50 http://localhost:99999""".split() + [
                "", "http://", "http://local host", "http://localhost\n.example.com", "https://staging.example.com ", "http://localhost:"]:
            with self.subTest(address), self.assertRaisesRegex(Refused, "only .*localhost.*staging"):
                simulate.target(address)

    def test_the_command_refuses_before_it_connects(self):
        said = io.StringIO()
        with contextlib.redirect_stderr(said), self.assertRaises(SystemExit) as stopped:
            simulate.main(["https://utp.example.com"])
        self.assertEqual(stopped.exception.code, 2)
        self.assertIn("only", said.getvalue())

    def test_stops_services_only_on_this_computer(self):
        said = io.StringIO()
        with contextlib.redirect_stderr(said), self.assertRaises(SystemExit) as stopped:
            simulate.main(["https://staging.example.com", "--outage", "backend:60"])
        self.assertEqual(stopped.exception.code, 2)
        self.assertIn("by-hand", said.getvalue())


class Site(http.server.BaseHTTPRequestHandler):
    """Answers with what the test put in `answers`, and remembers what was asked."""

    def do_GET(self):
        self.server.asked.append(self.path)
        status, headers, body = self.server.answers.get(self.path, (404, {}, ""))
        self.send_response(status)
        for name, value in headers.items():
            self.send_header(name, value)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body.encode())

    def log_message(self, *_):
        pass


@contextlib.contextmanager
def site(answers):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Site)
    server.answers, server.asked = answers, []
    server.origin = f"http://localhost:{server.server_port}"
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        yield server
    finally:
        server.shutdown()
        server.server_close()


class Redirects(unittest.TestCase):
    def test_never_leaves_the_target(self):
        with site({}) as other, site({}) as chosen:
            for address in (other.origin + "/", other.origin.replace("http:", ""), "https://example.com/", "http://localhost@example.com/"):
                with self.subTest(address):
                    chosen.answers["/"] = (302, {"Location": address}, "")
                    with self.assertRaises(Refused):
                        simulate.Browser(simulate.target(chosen.origin)).open("/")
            self.assertEqual(other.asked, [])

    def test_follows_one_inside_the_target_with_its_cookies(self):
        with site({"/next": (200, {}, "here")}) as chosen:
            chosen.answers["/"] = (302, {"Location": "/next", "Set-Cookie": "a=b; Path=/"}, "")
            self.assertEqual(simulate.Browser(simulate.target(chosen.origin)).open("/").body, b"here")

    def test_does_not_send_on_a_connection_that_was_idle_for_long(self):
        """The server closes one without notice, and only a GET is ever repeated."""
        class Impatient(Site):
            protocol_version, timeout = "HTTP/1.1", 0.2
            do_POST = Site.do_GET
        with site({"/": (200, {}, "{}")}) as server, unittest.mock.patch.object(simulate, "IDLE", 0.1):
            server.RequestHandlerClass = Impatient
            browser = simulate.Browser(simulate.target(server.origin))
            for _ in range(2):
                self.assertEqual(browser.open("/", method="POST").text, "{}")
                time.sleep(0.5)

    def test_refuses_a_tunnel_or_a_name_that_leads_to_another_installation(self):
        with site({}) as chosen:
            path = "/auth/realms/utp/.well-known/openid-configuration"
            chosen.answers[path] = (200, {}, json.dumps({"issuer": "https://utp.example.com/auth/realms/utp"}))
            with self.assertRaisesRegex(Refused, "says that it is https://utp.example.com"):
                simulate.confirm(simulate.target(chosen.origin))
            chosen.answers[path] = (200, {}, json.dumps({"issuer": chosen.origin + "/auth/realms/utp"}))
            simulate.confirm(simulate.target(chosen.origin))


class Codec(unittest.TestCase):
    def test_packs_several_positions(self):
        records = [(1_560_161_086_000, -25.9, 32.5, 40), (1_560_161_096_000, -25.9, 32.501, 40)]
        packet = simulate.packet(records)
        size = struct.unpack(">I", packet[4:8])[0]
        self.assertEqual(len(packet), 8 + size + 4)
        self.assertEqual((packet[8], packet[9], packet[-5]), (8, 2, 2))
        self.assertEqual(struct.unpack(">Q", packet[10:18])[0], 1_560_161_086_000)
        self.assertEqual(struct.unpack(">ii", packet[19:27]), (325_000_000, -259_000_000))

    def test_checksum(self):
        self.assertEqual(simulate.crc16(b"123456789"), 0xBB3D)  # The published check value of CRC-16/ARC.


SOUTH = -25.9
OUTSIDE, INSIDE = simulate.GATE - 0.01, simulate.GATE + 0.01
START = 1_800_000_000  # 2027-01-15 08:00 UTC, 10:00 in Maputo


def good_run(sides="OOIIIOOO", **changes):
    """One vehicle that enters at the third position and leaves at the sixth, and everything went well."""
    at = [START + 10 * i for i in range(len(sides))]
    track = [(t * 1000, SOUTH, INSIDE if side == "I" else OUTSIDE) for t, side in zip(at, sides)]
    run = Run()
    run.emailed = ["a@utp.example"]
    run.names = {"v": "Sim 1"}
    run.recorded = run.route = {"v": track}
    run.stored = {"v": list(track)}
    run.alerts = [("v", "GEOFENCE_ENTERED", at[2] * 1000), ("v", "GEOFENCE_EXITED", at[5] * 1000)]
    run.mails = [("a@utp.example", "Sim 1 entrou em Zona em 15/01/2027 às 10:00."),
                 ("a@utp.example", "Sim 1 saiu de Zona em 15/01/2027 às 10:00.")]
    run.arrivals = [(t + 1, 1.0) for t in at]
    run.dashboards = [(t + 4, 4.0) for t in at]
    run.histories = [(t, 0.2) for t in at]
    for name, value in changes.items():
        setattr(run, name, value)
    return run


class Verdict(unittest.TestCase):
    def assertProblem(self, pattern, run):
        self.assertRegex("\n".join(simulate.problems(run)), pattern)

    def test_nothing_wrong(self):
        self.assertEqual(simulate.problems(good_run()), [])

    def test_a_missing_position(self):
        run = good_run()
        del run.stored["v"][3]
        self.assertProblem("1 of 8 positions are missing", run)

    def test_a_position_stored_twice_or_never_sent(self):
        run = good_run()
        run.stored["v"].append(run.stored["v"][0])
        self.assertProblem("1 stored positions are duplicated or were never sent", run)

    def test_a_position_stored_somewhere_else(self):
        run = good_run()
        run.stored["v"][0] = (run.stored["v"][0][0], 0.0, 0.0)
        self.assertProblem("1 of 8 positions are missing", run)

    def test_a_missing_alert(self):
        run = good_run()
        del run.alerts[1], run.mails[1]
        self.assertProblem("1 expected alerts are missing", run)

    def test_a_duplicated_alert(self):
        run = good_run()
        run.alerts.append(run.alerts[0])
        self.assertProblem("1 alerts are duplicated", run)

    def test_an_alert_repeated_at_another_moment(self):
        """Entering twice without leaving is one crossing reported twice, also in an outage."""
        run = good_run(outage=True, failures=[(START + 30, "GET")])
        run.alerts.insert(1, ("v", "GEOFENCE_ENTERED", (START + 40) * 1000))
        self.assertProblem("1 alerts are duplicated", run)

    def test_an_alert_that_nothing_explains(self):
        run = good_run()
        run.alerts.append(("v", "OFFLINE", START * 1000))
        self.assertProblem("1 alerts were not expected: OFFLINE", run)

    def test_a_duplicated_and_a_missing_email(self):
        run = good_run()
        run.mails[1] = run.mails[0]
        self.assertProblem("(?s)1 emails are duplicated.*1 emails are missing", run)

    def test_an_email_to_someone_who_wants_none(self):
        run = good_run()
        run.mails.append(("b@utp.example", run.mails[0][1]))
        self.assertProblem("1 emails are duplicated or were not expected", run)

    def test_the_targets(self):
        self.assertProblem("position to reach the API: 10.0 s, target under 10 s", good_run(arrivals=[(START, 10.0)] * 20))
        self.assertProblem("position to reach the map: 11.0 s, target under 10 s", good_run(dashboards=[(START, 11.0)] * 20))
        self.assertProblem("24-hour history: 500 ms, target under 500 ms", good_run(histories=[(START, 0.5)] * 20))

    def test_the_slowest_of_twenty_is_not_the_95th_percentile_but_the_second_slowest_is(self):
        self.assertEqual(simulate.problems(good_run(histories=[(START, 0.1)] * 19 + [(START, 9)])), [])
        self.assertProblem("24-hour history", good_run(histories=[(START, 0.1)] * 18 + [(START, 9)] * 2))

    def test_what_was_not_measured_has_not_passed(self):
        for name in ("arrivals", "dashboards", "histories"):
            self.assertProblem("nothing was measured", good_run(**{name: []}))

    def test_a_failure_without_an_outage(self):
        self.assertProblem("1 requests or deliveries failed: GET /tracking/latest 500",
                           good_run(failures=[(START, "GET /tracking/latest 500")]))


class Outage(unittest.TestCase):
    """UTP is away from 100 s to 160 s of a run of 400 s."""

    def run_with_outage(self, **changes):
        run = good_run("O" * 41, outage=True, failures=[(START + t, "GET") for t in range(100, 160, 5)])
        run.alerts, run.mails = [], []
        for name, value in changes.items():
            setattr(run, name, value)
        return run

    def test_slowness_during_it_is_not_judged_but_a_lost_position_is(self):
        run = self.run_with_outage()
        run.arrivals += [(START + 165, 60.0)] * 20
        self.assertEqual(simulate.problems(run), [])
        del run.stored["v"][12]
        self.assertRegex("\n".join(simulate.problems(run)), "1 of 41 positions are missing")

    def test_slowness_after_it_is_judged(self):
        run = self.run_with_outage()
        run.arrivals += [(START + 300, 60.0)] * 20
        self.assertRegex("\n".join(simulate.problems(run)), "reach the API")

    def test_a_crossing_during_it_may_be_noticed_late_or_not_at_all(self):
        run = good_run("O" * 12 + "I" * 29, outage=True, failures=[(START + t, "GET") for t in range(100, 160, 5)], alerts=[], mails=[])
        self.assertEqual(simulate.problems(run), [])

    def test_a_crossing_after_it_must_be_noticed(self):
        run = good_run("O" * 30 + "I" * 11, outage=True, failures=[(START + t, "GET") for t in range(100, 160, 5)], alerts=[], mails=[])
        self.assertIn("1 expected alerts are missing", simulate.problems(run))

    def test_failures_that_come_back_later_are_a_problem(self):
        run = self.run_with_outage()
        run.failures.append((START + 300, "GET"))
        self.assertRegex("\n".join(simulate.problems(run)), "1 requests or deliveries failed")

    def test_an_outage_that_nobody_noticed_proves_nothing(self):
        self.assertIn("no outage was noticed", simulate.problems(self.run_with_outage(failures=[])))

    def test_a_run_that_ends_before_recovery_proves_nothing(self):
        run = self.run_with_outage()
        run.arrivals = [(at, seconds) for at, seconds in run.arrivals if at < START + 160]
        self.assertRegex("\n".join(simulate.problems(run)), "nothing was measured after the outage")


class Parts(unittest.TestCase):
    """Two outages one after another: what is lost or duplicated belongs to the one during which it was recorded."""

    def setUp(self):
        self.first = good_run("OOOOOO", outage=True, failures=[(START + 20, "GET")], alerts=[], mails=[])
        self.first.arrivals.append((START + 59, 1.0))
        self.second = Run("db", outage=True, start=START + 120, before=self.first)
        self.second.failures = [(START + 200, "GET")]
        self.second.arrivals = self.second.dashboards = self.second.histories = [(START + 130, 0.1), (START + 300, 0.1)]
        for i in range(20):
            position = ((START + 120 + 10 * i) * 1000, SOUTH, INSIDE)
            self.second.recorded["v"].append(position)
            self.second.route["v"].append(position)
        self.second.stored = {"v": list(self.second.recorded["v"])}
        self.entered = ("v", "GEOFENCE_ENTERED", (START + 120) * 1000)
        self.mail = ("a@utp.example", "Sim 1 entrou em Zona em 15/01/2027 às 10:02.")

    def judge(self, alerts, mails):
        for run in (self.first, self.second):
            run.take(alerts, mails)
        return simulate.problems(self.first), simulate.problems(self.second)

    def test_a_crossing_between_them_is_noticed_in_the_second(self):
        self.assertEqual(self.judge([self.entered], [self.mail]), ([], []))
        self.assertEqual(self.judge([], []), ([], ["1 expected alerts are missing"]))

    def test_a_loss_in_the_first_is_not_one_of_the_second(self):
        del self.first.stored["v"][2]
        self.assertEqual(self.judge([self.entered], [self.mail]), (["1 of 6 positions are missing"], []))

    def test_a_loss_in_the_second_is_not_one_of_the_first(self):
        del self.second.stored["v"][2]
        self.assertEqual(self.judge([self.entered], [self.mail]), ([], ["1 of 20 positions are missing"]))

    def test_duplicates_belong_to_the_second(self):
        first, second = self.judge([self.entered] * 2, [self.mail] * 2)
        self.assertEqual((first, second), ([], ["1 alerts are duplicated", "1 emails are duplicated or were not expected"]))

    def test_which_services_and_how_long(self):
        self.assertEqual(simulate.outage("traccar,backend:30", True), (["traccar", "backend"], 30))
        for wrong in ("backend", "backend:", "web:30", "backend:30;ls", "--all:30", "backend db:30", ""):
            with self.subTest(wrong), self.assertRaises(Refused):
                simulate.outage(wrong, True)



class Surprises(unittest.TestCase):
    """What nobody foresaw must fail the run, and not end a member or tracker in silence."""

    def test_an_answer_that_makes_no_sense_is_a_failure_and_the_member_goes_on(self):
        for answer in (b"not json, secret", b'{"now": "2026-12-25T10:00:00Z"}', b"[]"):
            with self.subTest(answer):
                run, stop, asked = Run(), threading.Event(), []

                def api(path, **_):
                    asked.append(path)
                    if asked.count("/tracking/latest") == 2:
                        stop.set()
                    return simulate.Answer("", answer)
                with unittest.mock.patch.object(simulate.random, "uniform", return_value=0), \
                        unittest.mock.patch.object(simulate.time, "monotonic", side_effect=itertools.count(0, 10)):
                    simulate.use(unittest.mock.Mock(api=api), run, set(), threading.Lock(), ["v"], stop)
                self.assertEqual(asked.count("/tracking/latest"), 2)
                self.assertEqual(len(run.failures), 2)
                self.assertNotIn("secret", str(run.failures))
                self.assertRegex("\n".join(simulate.problems(run)), "2 requests or deliveries failed")

    def test_a_confirmation_that_makes_no_sense_is_a_failure_and_starts_a_new_connection(self):
        run = Run()
        tracker = simulate.Tracker(None, None, run, 0, "1", False)
        connection = tracker.connection = unittest.mock.Mock()
        tracker.waiting = [(0, 0, 0, 0)]
        with unittest.mock.patch.object(simulate, "send", side_effect=struct.error("secret")):
            tracker.try_to_deliver()
        self.assertEqual([what for _, what in run.failures], ["tracker error"])
        self.assertEqual(len(tracker.waiting), 1)
        self.assertIsNone(tracker.connection)
        connection.close.assert_called()

    def test_trackers_are_revoked_when_the_preparation_fails_halfway(self):
        asked = []

        class Someone:
            def __init__(self, place, email, *_):
                self.email = email

            def sign_in(self):
                pass

            def join(self, mailbox):
                pass

            def api(self, path, body=None, method=None):
                asked.append(path)
                if path == "/geofences":
                    raise simulate.Failed("POST /geofences 400", 400)
                return simulate.Answer("", json.dumps({"id": f"{len(asked)}"}).encode())
        options = unittest.mock.Mock(members=2, trackers=3)
        with unittest.mock.patch.object(simulate, "Person", Someone), contextlib.redirect_stdout(io.StringIO()), self.assertRaises(simulate.Failed):
            simulate.prepare(None, options, Run(), "sim-1", None, None)
        self.assertEqual(len([path for path in asked if path.endswith("/revoke")]), 3)


if __name__ == "__main__":
    unittest.main()
