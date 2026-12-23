import json
import os
import tempfile
import time
import traceback
import unittest
from unittest import mock

import seadanse
from seadanse import Seadanse, SeadanseError

from mock_api import (
    ASSET_ID,
    FILE_ID,
    MP4,
    PROCESSING,
    RUN_ID,
    MockApi,
    accepted,
    drop,
    fail,
    hang,
    ok,
    raw,
    reply,
)

API_KEY = "sd_live_" + "k" * 43
PNG = b"\x89PNG\r\n\x1a\n" + b"\x01" * 24
JPEG = b"\xff\xd8\xff" + b"\0" * 9
WEBP = b"RIFF\x10\0\0\0WEBPVP8 "
SUBMIT = "POST /api/v1/generations"
STATUS = f"GET /api/v1/generations/{RUN_ID}"
FILE = f"{STATUS}/files/{FILE_ID}"
JOB = {"model": "seedance-2.0-mini", "prompt": "A sunrise", "max_credits": 24}


class ClientTest(unittest.TestCase):
    def setup_client(self, script=None, **options):
        self.mock = MockApi(script)
        self.addCleanup(self.mock.close)
        return Seadanse(
            API_KEY,
            base_url=self.mock.base_url,
            **{"retry_delay": 0.001, **options},
        )

    def rejected(self, code, action, *args, **kwargs):
        """Runs ``action``, expects a SeadanseError and returns it."""
        with self.assertRaises(SeadanseError) as caught:
            action(*args, **kwargs)
        error = caught.exception
        self.assertEqual(error.code, code, error)
        printed = "".join(
            traceback.format_exception(type(error), error, error.__traceback__)
        )
        self.assertNotIn(API_KEY, printed + repr(vars(error)))
        return error

    def test_account_models_credits_and_quote(self):
        client = self.setup_client()
        self.assertEqual(client.get_account().scopes, ["account:read"])
        model = client.list_models()[0]
        self.assertEqual(model.id, "seedance-2.0-mini")
        self.assertEqual(
            (model.min_duration_seconds, model.max_duration_seconds), (4, 15)
        )
        credits = client.get_credits()
        self.assertEqual((credits.credits, credits.can_download), (500, True))
        quote = client.quote(
            model="seedance-2.0-mini", duration_seconds=4, resolution="480p"
        )
        self.assertEqual(quote.credits, 24)
        self.assertEqual(
            json.loads(self.mock.to("POST /api/v1/quotes")[0].body),
            {"model": "seedance-2.0-mini", "durationSeconds": 4, "resolution": "480p"},
        )
        for seen in self.mock.api.requests:
            self.assertEqual(seen.headers["authorization"], f"Bearer {API_KEY}")
            self.assertEqual(
                seen.headers["user-agent"], f"seadanse-python/{seadanse.__version__}"
            )

    def test_image_to_mp4_sends_the_api_key_to_the_api_only(self):
        client = self.setup_client()
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        image = os.path.join(folder.name, "photo.png")
        output_path = os.path.join(folder.name, "video.mp4")
        with open(image, "wb") as target:
            target.write(PNG)
        statuses = []
        result = client.generate_video(
            **JOB,
            duration_seconds=4,
            resolution="480p",
            aspect_ratio="9:16",
            image=image,
            output_path=output_path,
            request_id="order-0001",
            interval=0.001,
            on_update=lambda generation: statuses.append(generation.status),
        )

        self.assertEqual(result.run_id, RUN_ID)
        self.assertEqual(result.request_id, "order-0001")
        self.assertEqual(result.credits, 24)
        self.assertEqual(result.file_id, FILE_ID)
        self.assertEqual(result.image_asset_id, ASSET_ID)
        self.assertEqual(result.video, MP4)
        with open(output_path, "rb") as written:
            self.assertEqual(written.read(), MP4)
        self.assertEqual(statuses, ["queued", "queued", "processing", "succeeded"])

        ticket = self.mock.to("POST /api/v1/uploads")[0]
        self.assertEqual(
            json.loads(ticket.body),
            {"contentType": "image/png", "contentLength": len(PNG)},
        )
        submit = self.mock.to(SUBMIT)[0]
        self.assertEqual(submit.headers["idempotency-key"], "order-0001")
        self.assertEqual(
            json.loads(submit.body),
            {
                "model": "seedance-2.0-mini",
                "prompt": "A sunrise",
                "maxCredits": 24,
                "durationSeconds": 4,
                "resolution": "480p",
                "aspectRatio": "9:16",
                "imageAssetId": ASSET_ID,
            },
        )

        self.assertEqual(len(self.mock.external.requests), 2)
        upload, media = self.mock.external.requests
        self.assertEqual(upload.path, "/upload")
        self.assertEqual(upload.headers["x-upload-token"], "upload-token")
        self.assertEqual(upload.headers["content-type"], "image/png")
        self.assertEqual(upload.headers["content-length"], str(len(PNG)))
        self.assertEqual(upload.body, PNG)
        self.assertEqual(media.path, "/media/video.mp4?grant=signed")
        for seen in (upload, media):
            self.assertNotIn("authorization", seen.headers)
            self.assertNotIn(API_KEY, repr(seen.headers))
        for seen in self.mock.api.requests:
            self.assertEqual(seen.headers["authorization"], f"Bearer {API_KEY}")

    def test_an_unexpected_api_redirect_is_not_followed(self):
        def redirect(handler):
            location = f"{self.mock.external.url}/steal"
            raw(302, headers={"Location": location})(handler)

        client = self.setup_client({"GET /api/v1/me": [redirect]}, max_retries=0)
        self.rejected("INVALID_RESPONSE", client.get_account)
        self.assertEqual(self.mock.external.requests, [])

    def test_a_lost_answer_is_retried_with_the_same_request_id_and_body(self):
        client = self.setup_client(
            {
                SUBMIT: [
                    drop,
                    fail(500, "SERVER_ERROR"),
                    accepted({"Idempotency-Replayed": "true"}),
                ]
            }
        )
        submission = client.create_generation(**JOB)
        attempts = self.mock.to(SUBMIT)
        self.assertEqual(len(attempts), 3)
        self.assertTrue(submission.replayed)
        self.assertRegex(submission.request_id, r"^[0-9a-f-]{36}$")
        for attempt in attempts:
            self.assertEqual(attempt.headers["idempotency-key"], submission.request_id)
            self.assertEqual(attempt.body, attempts[0].body)

    def test_submission_pending_honors_retry_after(self):
        client = self.setup_client(
            {
                SUBMIT: [
                    fail(409, "SUBMISSION_PENDING", headers={"Retry-After": "1"}),
                    accepted(),
                ]
            }
        )
        started_at = time.monotonic()
        client.create_generation(**JOB, request_id="order-0002")
        self.assertGreaterEqual(time.monotonic() - started_at, 0.95)
        self.assertEqual(
            [seen.headers["idempotency-key"] for seen in self.mock.to(SUBMIT)],
            ["order-0002", "order-0002"],
        )

    def test_an_unresolved_submission_reports_how_to_resume_it(self):
        client = self.setup_client({SUBMIT: [drop]}, max_retries=1)
        error = self.rejected(
            "NETWORK_ERROR",
            client.generate_video,
            **JOB,
            image=PNG,
            request_id="order-0003",
        )
        self.assertEqual(len(self.mock.to(SUBMIT)), 2)
        self.assertTrue(error.submission_uncertain)
        self.assertEqual(error.request_id, "order-0003")
        self.assertEqual(error.image_asset_id, ASSET_ID)
        self.assertIn("order-0003", error.message)
        self.assertIn(ASSET_ID, error.message)

    def test_a_stored_rejection_is_final(self):
        client = self.setup_client(
            {
                SUBMIT: [
                    fail(
                        503,
                        "SUBMISSION_INTERRUPTED",
                        headers={"Idempotency-Replayed": "true"},
                    )
                ]
            }
        )
        error = self.rejected("SUBMISSION_INTERRUPTED", client.create_generation, **JOB)
        self.assertEqual(len(self.mock.to(SUBMIT)), 1)
        self.assertTrue(error.replayed)
        self.assertFalse(error.submission_uncertain)

    def test_rejections_are_reported_once_without_a_retry(self):
        for status, code in (
            (400, "INVALID_JSON"),
            (401, "UNAUTHORIZED"),
            (402, "PAYMENT_REQUIRED"),
            (402, "INSUFFICIENT_CREDITS"),
            (403, "FORBIDDEN"),
            (403, "CONTENT_BLOCKED"),
            (404, "NOT_FOUND"),
            (409, "BUDGET_EXCEEDED"),
            (409, "IDEMPOTENCY_CONFLICT"),
            (409, "ASSET_NOT_READY"),
            (413, "PAYLOAD_TOO_LARGE"),
            (422, "VALIDATION_ERROR"),
            (429, "CONCURRENCY_LIMIT"),
        ):
            with self.subTest(code=code):
                client = self.setup_client(
                    {SUBMIT: [fail(status, code, f"Reason: {code}")]}
                )
                error = self.rejected(
                    code, client.create_generation, **JOB, request_id="order-0004"
                )
                self.assertEqual(error.status, status)
                self.assertEqual(error.message, f"Reason: {code}")
                self.assertEqual(error.trace_id, "trace-1")
                self.assertEqual(error.request_id, "order-0004")
                self.assertFalse(error.submission_uncertain)
                self.assertEqual(len(self.mock.to(SUBMIT)), 1)

    def test_rate_limited_is_retried_then_reported(self):
        limited = fail(429, "RATE_LIMITED", headers={"Retry-After": "0"})
        client = self.setup_client(
            {
                "GET /api/v1/me": [limited, ok({"id": "user-1", "scopes": []})],
                "GET /api/v1/credits": [limited],
            }
        )
        self.assertEqual(client.get_account().id, "user-1")
        error = self.rejected("RATE_LIMITED", client.get_credits)
        self.assertEqual((error.status, error.retry_after), (429, 0))
        self.assertEqual(len(self.mock.to("GET /api/v1/credits")), 3)

    def test_a_non_json_error_page_becomes_http_error(self):
        client = self.setup_client(
            {"GET /api/v1/me": [raw(502, b"<html>bad gateway</html>")]}, max_retries=0
        )
        self.assertEqual(self.rejected("HTTP_ERROR", client.get_account).status, 502)

    def test_an_incomplete_answer_is_invalid(self):
        client = self.setup_client(
            {"GET /api/v1/me": [ok({"id": "user-1"})]}, max_retries=0
        )
        self.rejected("INVALID_RESPONSE", client.get_account)

    def test_a_silent_api_ends_in_request_timeout(self):
        client = self.setup_client(
            {"GET /api/v1/me": [hang]}, timeout=0.05, max_retries=1
        )
        self.rejected("REQUEST_TIMEOUT", client.get_account)
        self.assertEqual(len(self.mock.to("GET /api/v1/me")), 2)

    def test_waiting_stops_at_the_deadline_and_names_the_uncancelled_run(self):
        client = self.setup_client({STATUS: [PROCESSING]})
        error = self.rejected(
            "WAIT_TIMEOUT", client.generate_video, **JOB, interval=0.1, wait_timeout=1
        )
        self.assertEqual(error.run_id, RUN_ID)
        self.assertIn(RUN_ID, error.message)
        self.assertIn("not cancelled", error.message)
        self.assertEqual(len(self.mock.to(SUBMIT)), 1)
        self.assertTrue(2 <= len(self.mock.to(STATUS)) <= 11)

    def test_a_failed_status_check_does_not_abandon_the_run(self):
        client = self.setup_client(
            {
                STATUS: [
                    drop,
                    fail(503, "SERVICE_UNAVAILABLE"),
                    fail(429, "RATE_LIMITED", headers={"Retry-After": "0"}),
                    ok({"runId": RUN_ID, "status": "succeeded", "files": []}),
                ]
            },
            max_retries=0,
        )
        generation = client.wait_for_generation(RUN_ID, interval=0.001)
        self.assertEqual(generation.status, "succeeded")

    def test_a_failed_run_raises_with_its_run_id(self):
        failed = {
            "runId": RUN_ID,
            "status": "failed",
            "files": [],
            "error": {"code": "GENERATION_FAILED", "message": "Generation failed."},
        }
        client = self.setup_client({STATUS: [ok(failed)]})
        error = self.rejected("GENERATION_FAILED", client.generate_video, **JOB)
        self.assertEqual(error.run_id, RUN_ID)
        self.assertIsNone(error.status)

    def test_an_expired_media_address_is_replaced_by_a_fresh_one(self):
        client = self.setup_client({"GET /media/video.mp4": [raw(403), raw(200, MP4)]})
        self.assertEqual(client.download_file(RUN_ID, FILE_ID), MP4)
        self.assertEqual(len(self.mock.to(FILE)), 2)

    def test_a_refused_download_keeps_the_run_id(self):
        client = self.setup_client({FILE: [fail(402, "PAYMENT_REQUIRED")]})
        error = self.rejected(
            "PAYMENT_REQUIRED", client.generate_video, **JOB, interval=0.001
        )
        self.assertEqual(error.run_id, RUN_ID)

    def test_image_types_are_recognized_from_their_bytes(self):
        client = self.setup_client()
        for content, expected in (
            (JPEG, "image/jpeg"),
            (bytearray(PNG), "image/png"),
            (memoryview(WEBP), "image/webp"),
        ):
            self.assertEqual(client.upload_image(content).content_type, expected)

    def test_images_are_checked_before_anything_is_sent(self):
        client = self.setup_client()
        limit = 10 * 1024 * 1024
        gif = b"GIF89a.........."
        self.rejected("UNSUPPORTED_IMAGE_TYPE", client.generate_video, **JOB, image=gif)
        self.rejected("IMAGE_TOO_LARGE", client.upload_image, PNG.ljust(limit + 1))
        self.rejected("INVALID_ARGUMENT", client.upload_image, b"")
        self.rejected("INVALID_ARGUMENT", client.upload_image, "/no/such.png")
        self.rejected(
            "UNSUPPORTED_IMAGE_TYPE",
            client.create_upload,
            content_type="image/gif",
            content_length=9,
        )
        self.assertEqual(self.mock.api.requests, [])
        uploaded = client.upload_image(PNG.ljust(limit))
        self.assertEqual(uploaded.content_length, limit)

    def test_a_rejected_upload_stops_before_the_generation(self):
        client = self.setup_client(
            {"POST /upload": [reply(401, {"error": "content_length_mismatch"})]}
        )
        error = self.rejected("UPLOAD_FAILED", client.generate_video, **JOB, image=PNG)
        self.assertEqual(error.status, 401)
        self.assertIn("content_length_mismatch", error.message)
        self.assertEqual(self.mock.to(SUBMIT), [])

    def test_bad_arguments_are_caught_before_spending(self):
        client = self.setup_client()
        for extra in (
            {"request_id": "short"},
            {"image": PNG, "image_asset_id": ASSET_ID},
            {"output_path": "/no/such/folder/video.mp4"},
            {"interval": 0},
            {"wait_timeout": float("nan")},
        ):
            with self.subTest(extra=list(extra)):
                self.rejected("INVALID_ARGUMENT", client.generate_video, **JOB, **extra)
        self.rejected("INVALID_ARGUMENT", client.get_generation, "../me")
        self.assertEqual(self.mock.api.requests, [])

    def test_client_options_are_validated_and_the_key_stays_private(self):
        with mock.patch.dict(os.environ, {"SEADANSE_API_KEY": ""}):
            self.rejected("INVALID_ARGUMENT", Seadanse)
        with mock.patch.dict(os.environ, {"SEADANSE_API_KEY": API_KEY}):
            self.assertNotIn(API_KEY, repr(Seadanse()))
        self.rejected("INVALID_ARGUMENT", Seadanse, f"Bearer {API_KEY}")
        for base_url in ("http://example.com/api/v1", "https://[abc", "https://"):
            with self.subTest(base_url=base_url):
                self.rejected("INVALID_ARGUMENT", Seadanse, API_KEY, base_url=base_url)


if __name__ == "__main__":
    unittest.main()
