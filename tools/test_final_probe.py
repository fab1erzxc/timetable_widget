import os
import tempfile
import unittest

import final_probe


REAL_UNAUTHENTICATED_STD18_HTML = (
    "<html><head><title></title>"
    "<script>window.top.location.reload();</script>"
    "</head><body>Access Denied</body></html>"
)


class ClassifyStd18ResponseTest(unittest.TestCase):
    def test_unauthenticated_access_denied_page_is_auth_required(self) -> None:
        verdict, reason = final_probe.classify_std18_response(
            status_code=200,
            html=REAL_UNAUTHENTICATED_STD18_HTML,
            final_url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        self.assertEqual(verdict, "AUTH_REQUIRED")
        self.assertIn("Access Denied", reason)

    def test_recaptcha_login_shell_is_auth_required(self) -> None:
        login_html = (
            '<!DOCTYPE html><html><head>'
            '<script src="https://www.google.com/recaptcha/api.js?render=explicit"></script>'
            '</head><body><div id="myCaptcha"></div></body></html>'
        )
        verdict, _ = final_probe.classify_std18_response(
            status_code=200,
            html=login_html,
            final_url="https://sis.final.edu.tr/",
        )
        self.assertEqual(verdict, "AUTH_REQUIRED")

    def test_http_401_or_403_is_auth_required(self) -> None:
        for code in (401, 403):
            verdict, _ = final_probe.classify_std18_response(
                status_code=code,
                html="<html><body>Unauthorized</body></html>",
                final_url="https://sis.final.edu.tr/std18/Default.aspx",
            )
            self.assertEqual(verdict, "AUTH_REQUIRED")

    def test_redirect_away_from_std18_is_auth_required(self) -> None:
        verdict, _ = final_probe.classify_std18_response(
            status_code=200,
            html="<html><body>Login</body></html>",
            final_url="https://sis.final.edu.tr/Login.aspx",
        )
        self.assertEqual(verdict, "AUTH_REQUIRED")

    def test_my_courses_attendance_table_is_access_ok(self) -> None:
        html = """
        <html><body>
          <h3>My Courses</h3>
          <table>
            <tr>
              <th>Course Code</th>
              <th>Course Name</th>
              <th>Absentiseeim Percentage</th>
              <th>Attendance Status</th>
            </tr>
            <tr>
              <td>AINE301</td>
              <td>BASIC SEARCH METHODS</td>
              <td>21%</td>
              <td>Present</td>
            </tr>
          </table>
        </body></html>
        """
        verdict, reason = final_probe.classify_std18_response(
            status_code=200,
            html=html,
            final_url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        self.assertEqual(verdict, "ACCESS_OK")
        self.assertIn("My Courses", reason)

    def test_standard_spelling_absenteeism_percentage_is_access_ok(self) -> None:
        html = (
            "<html><body><table><tr>"
            "<th>Course Code</th><th>Absenteeism Percentage</th><th>Attendance Status</th>"
            "</tr></table></body></html>"
        )
        verdict, _ = final_probe.classify_std18_response(
            status_code=200,
            html=html,
            final_url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        self.assertEqual(verdict, "ACCESS_OK")

    def test_uppercase_turkish_ders_kodu_and_devamsizlik_is_access_ok(self) -> None:
        html = (
            "<html><body><table><tr>"
            "<th>DERS KODU</th><th>DEVAMSIZLIK ORANI</th>"
            "</tr></table></body></html>"
        )
        verdict, _ = final_probe.classify_std18_response(
            status_code=200,
            html=html,
            final_url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        self.assertEqual(verdict, "ACCESS_OK")

    def test_unexpected_server_error_is_unknown(self) -> None:
        verdict, _ = final_probe.classify_std18_response(
            status_code=500,
            html="<html><body>Runtime Error</body></html>",
            final_url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        self.assertEqual(verdict, "UNKNOWN")


class _FakeResponse:
    def __init__(self, status_code: int, text: str, url: str) -> None:
        self.status_code = status_code
        self.text = text
        self.url = url


class _FakeSession:
    def __init__(self, response: _FakeResponse) -> None:
        self.response = response
        self.calls: list[dict] = []

    def get(self, url: str, **kwargs):
        self.calls.append({"url": url, **kwargs})
        return self.response


class ProbeStd18Test(unittest.TestCase):
    def test_probe_std18_sends_basic_auth_and_mobile_ua_and_writes_std18_html(self) -> None:
        fake_response = _FakeResponse(
            status_code=200,
            text=REAL_UNAUTHENTICATED_STD18_HTML,
            url="https://sis.final.edu.tr/std18/Default.aspx",
        )
        session = _FakeSession(fake_response)
        auth = ("202012345", "secret")

        with tempfile.TemporaryDirectory() as tmp_dir:
            status_code, final_url, verdict, reason = final_probe.probe_std18(
                session, auth, tmp_dir
            )

            self.assertEqual(status_code, 200)
            self.assertEqual(final_url, "https://sis.final.edu.tr/std18/Default.aspx")
            self.assertEqual(verdict, "AUTH_REQUIRED")
            self.assertIn("Access Denied", reason)

            saved_path = os.path.join(tmp_dir, "std18.html")
            self.assertTrue(os.path.isfile(saved_path))
            with open(saved_path, "r", encoding="utf-8") as fh:
                self.assertEqual(fh.read(), REAL_UNAUTHENTICATED_STD18_HTML)

        self.assertEqual(len(session.calls), 1)
        call = session.calls[0]
        self.assertEqual(call["url"], "https://sis.final.edu.tr/std18/Default.aspx")
        self.assertEqual(call["auth"], auth)
        self.assertEqual(call["headers"]["User-Agent"], final_probe.UA)


if __name__ == "__main__":
    unittest.main()
