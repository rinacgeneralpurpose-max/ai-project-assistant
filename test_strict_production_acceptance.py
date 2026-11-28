import unittest
from strict_production_acceptance import assess_strict


class StrictProductionAcceptanceTests(unittest.TestCase):
    def test_missing_key_fails_without_network(self):
        self.assertEqual(assess_strict(key=None)["status"], "fail")

    def test_all_readonly_routes_pass(self):
        report = {"checks": {x: "pass" for x in
                  ("projects", "dashboard", "activities", "operations")},
                  "writes_enabled": False}
        self.assertEqual(assess_strict(key="private", verify=lambda **_: report)["status"], "pass")

    def test_optional_operations_not_configured_is_failure(self):
        report = {"checks": {"projects": "pass", "dashboard": "pass",
                  "activities": "pass", "operations": "not_configured"},
                  "writes_enabled": False}
        self.assertEqual(assess_strict(key="private", verify=lambda **_: report)["status"], "fail")

    def test_operations_error_is_failure(self):
        report = {"checks": {"projects": "pass", "dashboard": "pass",
                  "activities": "pass", "operations": "fail"},
                  "writes_enabled": False}
        self.assertEqual(assess_strict(key="private", verify=lambda **_: report)["status"], "fail")

    def test_missing_route_is_failure(self):
        report = {"checks": {"projects": "pass"}, "writes_enabled": False}
        self.assertEqual(assess_strict(key="private", verify=lambda **_: report)["status"], "fail")

    def test_write_enabled_report_is_failure(self):
        report = {"checks": {x: "pass" for x in
                  ("projects", "dashboard", "activities", "operations")},
                  "writes_enabled": True}
        self.assertEqual(assess_strict(key="private", verify=lambda **_: report)["status"], "fail")


if __name__ == "__main__":
    unittest.main()
