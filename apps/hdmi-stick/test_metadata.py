import tempfile
import unittest
from pathlib import Path
from library import scan
from metadata import parse, Metadata, clean_title, matches, title_for

class MetadataTests(unittest.TestCase):
    def test_nfo(self):
        meta=parse(b"<movie><title>Film</title><year>2020</year><genre>Drama</genre><actor><name>Test</name></actor><runtime>90</runtime></movie>",".nfo")
        self.assertEqual((meta.title,meta.year,meta.genres,meta.cast,meta.runtime),("Film","2020",("Drama",),("Test",),"90"))

    def test_json(self):
        meta=parse(b'{"Name":"Film","ProductionYear":2020,"Genres":["Drama"],"RunTimeTicks":54000000000}',".json")
        self.assertEqual((meta.title,meta.runtime),("Film","90"))

    def test_title_cleanup(self):
        self.assertEqual(clean_title("Interstellar.2014.1080p.BluRay"), "Interstellar 2014")
        self.assertEqual(clean_title("Breaking.Bad"), "Breaking Bad")

    def test_search_and_artwork(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            folder = root / "Movies" / "Film"
            folder.mkdir(parents=True)
            video = folder / "Local.Film.1080p.mkv"
            video.touch()
            video.with_suffix(".json").write_text('{"Name":"Local Film","Genres":["Drama"],"ProductionYear":2020,"People":[{"Name":"Jane Doe"}]}')
            poster = folder / (video.stem + "-poster.jpg")
            poster.touch()
            items, warnings = scan([root])
            self.assertFalse(warnings)
            self.assertEqual(items[0].poster, poster)
            self.assertEqual(title_for(items[0]), "Local Film")
            self.assertTrue(matches(items[0], "jane film", "drama", "2020"))
            self.assertFalse(matches(items[0], year="2021"))

    def test_entity_rejected(self):
        self.assertEqual(parse(b'<!DOCTYPE movie [<!ENTITY x "x">]><movie><title>&x;</title></movie>',".nfo"),Metadata())

    def test_show_and_episode(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            show=root/"Series"/"Show"
            season=show/"Season 1"
            season.mkdir(parents=True)
            (show/"tvshow.nfo").write_text("<tvshow><title>Local Show</title></tvshow>")
            video=season/"S01E02.mkv"
            video.touch()
            video.with_suffix(".nfo").write_text("<episodedetails><title>Second</title></episodedetails>")
            items,warnings=scan([root])
            self.assertFalse(warnings)
            self.assertEqual(len(items),1)
            item=items[0]
            self.assertEqual(item.show,show)
            self.assertEqual(item.show_metadata.title,"Local Show")
            self.assertEqual((item.metadata.title,item.metadata.season,item.metadata.episode),("Second",1,2))

if __name__ == "__main__":
    unittest.main()
