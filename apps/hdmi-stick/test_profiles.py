import tempfile
import unittest
from profiles import Profiles

class ProfileTests(unittest.TestCase):
    def test_isolation_and_persistence(self):
        with tempfile.TemporaryDirectory() as root:
            p=Profiles(root)
            a=next(iter(p.data))
            b=p.create("Second","blue")
            p.toggle(a,"movie")
            p.record(a,"movie",50,100)
            p.record(b,"movie",100,100)
            q=Profiles(root)
            self.assertIn("movie",q.data[a]["favorites"])
            self.assertNotIn("movie",q.data[b]["favorites"])
            self.assertFalse(q.data[a]["history"]["movie"]["seen"])
            self.assertTrue(q.data[b]["history"]["movie"]["seen"])
            q.edit(b,"New","sealGray")
            q.delete(b)
            self.assertNotIn(b,Profiles(root).data)

    def test_limit(self):
        with tempfile.TemporaryDirectory() as root:
            p=Profiles(root)
            with self.assertRaises(ValueError):
                p.delete(next(iter(p.data)))
            for i in range(4): p.create(str(i),"red")
            with self.assertRaises(ValueError): p.create("Extra","red")

if __name__=="__main__":
    unittest.main()
