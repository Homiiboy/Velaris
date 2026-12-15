import unittest
from remote import parse_key, parse_event

class RemoteTests(unittest.TestCase):
    def test_press(self):
        for code,key in [("0","ENTER"),("1","UP"),("d","ESC"),("44","PLAY"),("45","STOP"),("49","FORWARD")]:
            self.assertEqual(parse_key("DEBUG: [123] key pressed: example ("+code+")"),key)

    def test_power_events(self):
        self.assertEqual(parse_event("TRAFFIC: [123] >> 0f:36"),"TV_STANDBY")
        self.assertEqual(parse_event("TRAFFIC: [123] >> 04:04"),"TV_WAKE")
        self.assertIsNone(parse_event("TRAFFIC: [123] >> 4f:36"))
        self.assertEqual(parse_key("DEBUG: key pressed: power (40)"),"POWER")

    def test_ignore_release_and_unknown(self):
        self.assertIsNone(parse_key("DEBUG: key released: up (1)"))
        self.assertIsNone(parse_key("DEBUG: key pressed: unknown (ff)"))
        self.assertIsNone(parse_key("unrelated line"))

if __name__ == "__main__":
    unittest.main()
