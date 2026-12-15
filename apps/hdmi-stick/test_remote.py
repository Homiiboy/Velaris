import unittest
from remote import parse_key

class RemoteTests(unittest.TestCase):
    def test_press(self):
        for code,key in [("0","ENTER"),("1","UP"),("d","ESC"),("44","PLAY"),("45","STOP"),("49","FORWARD")]:
            self.assertEqual(parse_key("DEBUG: [123] key pressed: example ("+code+")"),key)

    def test_ignore_release_and_unknown(self):
        self.assertIsNone(parse_key("DEBUG: key released: up (1)"))
        self.assertIsNone(parse_key("DEBUG: key pressed: unknown (ff)"))
        self.assertIsNone(parse_key("unrelated line"))

if __name__ == "__main__":
    unittest.main()
