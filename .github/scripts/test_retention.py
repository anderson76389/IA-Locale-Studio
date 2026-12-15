import hashlib
from pathlib import Path
import unittest
from unittest.mock import patch
import retention as r


def release(i):
    return dict(id=i, tag_name="v1.0."+str(i), published_at=f"2026-01-{i:02}", draft=False,
                prerelease=False, assets=[dict(id=j,name=n,state="uploaded",size=5)
                for j,n in enumerate(sorted(r.FILES | {"SHA256SUMS.txt"}))])


def download(args, **kw):
    d = Path(args[-1])
    for name in r.FILES:
        (d / name).write_bytes(b"hello")
    (d / "SHA256SUMS.txt").write_text("".join(hashlib.sha256(b"hello").hexdigest()+"  "+n+"\n" for n in r.FILES))


class Tests(unittest.TestCase):
    def test_count(self):
        for count in (1, 4, 5, 31, 105):
            rows = list(map(release, range(count)))
            for row in rows:
                row["published_at"] = str(row["id"]).zfill(5)
            keep, old = r.plan([dict(release(200),draft=True)] + rows, rows[-1], rows[-1]["tag_name"])
            self.assertEqual(keep, rows[::-1][:4])
            self.assertEqual(old, rows[::-1][4:])

    def test_block(self):
        for change in (dict(assets=[]),dict(prerelease=True),dict(draft=True)):
            with self.assertRaises(RuntimeError):
                r.plan([release(1),dict(release(2),**change)],release(2),"v1.0.2")
        with self.assertRaises(RuntimeError):
            r.plan([release(1),release(2)],release(1),"v1.0.1")

    @patch.dict(r.os.environ, GITHUB_SHA="main")
    def test_cleanup(self):
        rows = list(map(release, range(6)))
        def inventory(tag):
            return r.plan(rows,rows[-1],tag)
        def api(path,*args):
            if path=="git/ref/heads/main":
                return '{"object":{"sha":"main"}}'
            self.assertEqual(args,("--method","DELETE"))
            self.assertEqual(path,"releases/"+str(rows[0]["id"]))
            rows.pop(0)
        def corrupt(args,**kw):
            download(args)
            (Path(args[-1])/"IA-Locale-Studio.apk").write_bytes(b"broken")
        with patch.object(r,"inventory",inventory), patch.object(r,"api",api):
            with patch.object(r.subprocess,"run",corrupt), self.assertRaises(RuntimeError):
                r.clean("v1.0.5")
            self.assertEqual(len(rows),6)
            with patch.object(r.subprocess,"run",download):
                r.clean("v1.0.5")
                r.clean("v1.0.5")
            self.assertEqual([row["id"] for row in rows],[2,3,4,5])


if __name__ == "__main__":
    unittest.main()
