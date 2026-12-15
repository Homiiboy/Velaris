import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from library import scan, roots

class CatalogTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def put(self, name):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.touch()
        return path

    def test_categories_and_art(self):
        video = self.put("Velaris/Series/Show/Season 01/S01E01.MKV")
        poster = self.put("Velaris/Series/Show/poster.jpg")
        backdrop = self.put("Velaris/Series/Show/fanart.jpg")
        self.put("Movies/Film.mp4")
        self.put("Movies/notes.txt")
        items, warnings = scan([self.root])
        self.assertEqual(len(items), 2)
        self.assertEqual(warnings, [])
        entry = next(m for m in items if m.category == "Serien")
        self.assertEqual(entry.path, video)
        self.assertEqual(entry.poster, poster)
        self.assertEqual(entry.backdrop, backdrop)

    def test_empty_and_missing(self):
        self.assertEqual(scan([self.root]), ([], []))
        items, warnings = scan([self.root / "missing"])
        self.assertFalse(items)
        self.assertTrue(warnings)

    def test_duplicate_roots(self):
        self.put("Movies/Film.mp4")
        self.assertEqual(len(scan([self.root, self.root])[0]), 1)

    def test_external_symlinks(self):
        outside = self.put("secret.mp4")
        category = self.root / "Movies"
        category.mkdir()
        (category / "escape.mp4").symlink_to(outside)
        self.assertEqual(scan([self.root])[0], [])

    def test_explicit_root(self):
        with patch.dict("os.environ", {"VELARIS_MEDIA_ROOT": str(self.root)}):
            self.assertEqual(roots(), [self.root])

if __name__ == "__main__":
    unittest.main()
