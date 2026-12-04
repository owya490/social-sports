import importlib
import inspect
import json
import sys
import unittest
from datetime import datetime
from types import ModuleType, SimpleNamespace
from unittest.mock import Mock, patch

import pytz
import requests

constants = ModuleType("lib.constants")
constants.SYDNEY_TIMEZONE = pytz.timezone("Australia/Sydney")
constants.db = None
with patch.dict(sys.modules, {"lib.constants": constants}):
    commons = importlib.import_module("lib.emails.commons")
    delete_event = importlib.import_module("lib.emails.delete_event_notification")

EVENT_ID = "event-1"
INVALID_EMAIL_BODY = {"success": False, "error": {"path": "email", "message": "Invalid email"}}


def loops_response(status_code, body=None):
    response = requests.Response()
    response.status_code = status_code
    response._content = b"" if body is None else json.dumps(body).encode()
    return response


def fake_db():
    documents = {
        ("EventsMetadata", EVENT_ID): {"orderIds": ["order-1"]},
        ("DeletedEvents", EVENT_ID): {
            "name": "Social Volleyball",
            "price": 1500,
            "isActive": True,
            "userEmail": "organiser@example.com",
            "organiserId": "organiser-1",
            "startDate": datetime(2026, 12, 5, 18),
        },
        ("Orders", "order-1"): {
            "status": "APPROVED",
            "email": "a@a",
            "fullName": "Test",
            "tickets": ["ticket-1"],
        },
        ("Tickets", "ticket-1"): {"eventId": EVENT_ID, "status": "APPROVED"},
        ("Users/Active/Public", "organiser-1"): {"firstName": "Org"},
    }

    def collection(path):
        return SimpleNamespace(document=lambda doc_id: document(f"{path}/{doc_id}"))

    def document(path):
        collection_name, doc_id = path.rsplit("/", 1)
        data = documents.get((collection_name, doc_id))
        snapshot = SimpleNamespace(exists=data is not None, to_dict=lambda: data)
        return SimpleNamespace(get=lambda: snapshot, collection=lambda name: collection(f"{path}/{name}"))

    db = Mock()
    db.collection.side_effect = collection
    return db


class TestIsInvalidRecipientResponse(unittest.TestCase):
    def test_matches_only_loops_email_validation_errors(self):
        self.assertTrue(commons.is_invalid_recipient_response(loops_response(400, INVALID_EMAIL_BODY)))
        self.assertFalse(
            commons.is_invalid_recipient_response(loops_response(400, {"error": {"path": "transactionalId"}}))
        )
        self.assertFalse(commons.is_invalid_recipient_response(loops_response(500, INVALID_EMAIL_BODY)))
        self.assertFalse(commons.is_invalid_recipient_response(loops_response(400)))


class TestSendEmailOnDeleteEventV2(unittest.TestCase):
    def run_handler(self, attendee_response, organiser_response=None):
        db = fake_db()
        responses = iter([loops_response(200) if organiser_response is None else organiser_response] + [attendee_response] * 3)
        with patch.object(delete_event, "db", db), patch.object(commons, "db", db), patch.object(
            delete_event, "LOOPS_API_KEY", "test-key"
        ), patch.object(
            delete_event.requests, "post", side_effect=lambda *args, **kwargs: next(responses)
        ) as post, patch.object(delete_event.time, "sleep"), self.assertLogs(level="INFO") as logs:
            inspect.unwrap(delete_event.send_email_on_delete_event_v2)(SimpleNamespace(data={"eventId": EVENT_ID}))
        return post, [record.levelname for record in logs.records]

    def test_invalid_attendee_email_warns_without_retry(self):
        post, levels = self.run_handler(loops_response(400, INVALID_EMAIL_BODY))

        self.assertEqual(post.call_count, 2)
        self.assertIn("WARNING", levels)
        self.assertNotIn("ERROR", levels)

    def test_invalid_organiser_email_warns(self):
        post, levels = self.run_handler(
            loops_response(200), organiser_response=loops_response(400, INVALID_EMAIL_BODY)
        )

        self.assertEqual(post.call_count, 2)
        self.assertIn("WARNING", levels)
        self.assertNotIn("ERROR", levels)

    def test_transient_attendee_failure_still_retries_and_errors(self):
        post, levels = self.run_handler(loops_response(500, {"success": False}))

        self.assertEqual(post.call_count, 4)
        self.assertIn("ERROR", levels)


if __name__ == "__main__":
    unittest.main()
