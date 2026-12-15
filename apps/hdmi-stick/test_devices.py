import tempfile
import unittest
from pathlib import Path
from devices import Drive, mount_ids, snapshot, owner

class DeviceTests(unittest.TestCase):
    def test_mountinfo_escaped_names(self):
        data = r"42 20 8:1 / /media/user/My\040USB rw - vfat /dev/sda1 rw"
        self.assertEqual(mount_ids(data), {Path("/media/user/My USB"): "42:8:1"})

    def test_insert_remove_replace(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "USB"
            self.assertEqual(snapshot([path], {}), ())
            path.mkdir()
            first = snapshot([path], {path: "42:8:1"})
            second = snapshot([path], {path: "43:8:1"})
            self.assertEqual(len(first), 1)
            self.assertNotEqual(first, second)
            path.rmdir()
            self.assertEqual(snapshot([path], {}), ())

    def test_multiple_drives_and_owner(self):
        with tempfile.TemporaryDirectory() as directory:
            a = Path(directory) / "A"
            b = Path(directory) / "B"
            a.mkdir()
            b.mkdir()
            drives = snapshot([b,a,a], {})
            self.assertEqual(len(drives), 2)
            self.assertEqual(owner(b / "Movies" / "film.mkv", drives).path, b)
            self.assertIsNone(owner(Path(directory) / "AB" / "film.mkv", drives))

if __name__ == "__main__":
    unittest.main()
