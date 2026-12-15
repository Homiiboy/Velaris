import unittest
from pathlib import Path
from library import Media
from devices import Drive
from player import command, episode_queue

class PlayerTests(unittest.TestCase):
    def setUp(self):
        self.drive = Drive(Path("/media/user/USB"), "1")
    def media(self, name, category="Serien"):
        return Media(self.drive.path / name, category, None)
    def test_episode_order_and_isolation(self):
        a = self.media("Series/Show/Season 1/E2.mkv")
        b = self.media("Series/Show/Season 1/E10.mkv")
        c = self.media("Series/Show/Season 2/E1.mkv")
        other = self.media("Series/Other/E1.mkv")
        self.assertEqual(episode_queue(b, [c,other,b,a], self.drive), [a,b,c])
        args = command(b,[c,b,a,other],self.drive)
        self.assertIn("--playlist-start=1",args)
        self.assertEqual(args[args.index("--")+1:], [str(m.path) for m in [a,b,c]])
    def test_movies_play_individually(self):
        a = self.media("Movies/Film 1.mp4","Filme")
        b = self.media("Movies/Film 2.mp4","Filme")
        self.assertEqual(episode_queue(a,[a,b],self.drive),[a])
    def test_no_drive(self):
        a = self.media("Series/Show/E1.mkv")
        self.assertEqual(episode_queue(a,[a],None),[a])

if __name__ == "__main__":
    unittest.main()
