"""Exercise both frame directions, stale sessions, alias files and the captured probe."""
from pathlib import Path
from tempfile import TemporaryDirectory
import runpy,sys,unittest,uuid,base64
BASE=Path(__file__).resolve().parents[1]/'Integration'
sys.path.insert(0,str(BASE))
from monitor import snapshot

def synthetic_frames():
    # A checkout has no personal saves or captures. Use an equivalent small
    # fixture when the optional local recording is unavailable.
    session = "00000000-0000-4000-8000-000000000001"
    text = lambda s: base64.b64encode(s.encode()).decode()
    rows = ["\t".join(["RW1","1700000000000",session,"12","0",text("3 drafted"),"Clear","0"])]
    for idx in (499,502,505):
        rows.append("\t".join(["P",str(idx),"0","0","0","90","70","0","0","0","F",
                               text("Test"),text("Idle"),"0","0",text("Human")]))
    cells = ["g-0"] * (33*33)
    cells[547] = "wW0"
    return "\n".join(rows), "\n".join("".join(cells[i:i+33]) for i in range(0,len(cells),33))

parse=runpy.run_path(str(BASE/'check-mods.py'))['parse']
class AtlasChecks(unittest.TestCase):
    def setUp(self):
        self.tmp=TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.folder=Path(self.tmp.name)
        if (BASE/'Atlas/first-colony.frame').exists() and (BASE/'Atlas/first-grid.txt').exists():
            self.rw=(BASE/'Atlas/first-colony.frame').read_text('utf8')
            self.grid=(BASE/'Atlas/first-grid.txt').read_text('utf-8-sig')
        else:
            self.rw,self.grid=synthetic_frames()
        header=self.rw.splitlines()[0].split('\t')
        self.stamp=int(header[1])
        self.key=header[2]
        self.mc='\t'.join(['MC1',header[1],self.key,'12','0','0','0','100','3000','Clear','-','-','0','0','0','150','VGVzdA==','YWly'])+'\n'+self.grid
        self.save()
    def save(self):
        (self.folder/'mc.frame').write_text(self.mc,'utf8')
        (self.folder/'rw.frame').write_text(self.rw,'utf8')
    def test_live(self):
        mc,rw,grid,actors,live=snapshot(self.folder,self.stamp)
        self.assertTrue(live)
        self.assertEqual(len(grid),3267)
        self.assertEqual(grid[547*3:548*3],'wW0')
        self.assertEqual(sorted(p[0] for p in actors),[499,502,505])
        self.assertIn('3 drafted',base64.b64decode(rw[5]).decode())
    def test_expired(self):
        self.assertFalse(snapshot(self.folder,self.stamp+6000)[4])
    def test_optional_profile(self):
        enc=lambda x:base64.b64encode(x.encode()).decode()
        self.rw+='\nR\t499\tperson\t'+enc('Baseliner')+'\t'+enc('雾尾')+'\t'+enc('Tail_Furry')+'\n'
        self.rw+='R\t502\tperson\tbad\tbad\tbad\nP\tinvalid\n'
        self.save()
        actors=snapshot(self.folder,self.stamp)[3]
        self.assertEqual(len(actors),3)
        self.assertEqual(next(p for p in actors if p[0]==499)[8],'Human / 雾尾')
        self.assertEqual(next(p for p in actors if p[0]==502)[8],'Human')
    def test_session(self):
        self.mc=self.mc.replace(self.key,str(uuid.uuid4()))
        self.save()
        self.assertFalse(snapshot(self.folder,self.stamp)[4])
    def test_truncated(self):
        self.mc=self.mc[:-24];self.save()
        with self.assertRaises(ValueError):snapshot(self.folder,self.stamp)
    def test_size(self):
        self.rw+='x'*131073;self.save()
        with self.assertRaises(ValueError):snapshot(self.folder,self.stamp)
    def test_mapping(self):
        m=parse(BASE)
        self.assertEqual(m['goods']['copper'],['minecraft:copper_ingot','AtlasCopperIngot'])
        self.assertEqual(m['blocks']['minecraft:red_concrete'][0],'p')
        self.assertGreaterEqual(sum(v[1] is not None for v in m['defs'].values()),14)
    def test_reject_reused(self):
        for suffix in ['goods','blocks','defs']:
            f='atlas-'+suffix+'.tsv'
            (self.folder/f).write_bytes((BASE/f).read_bytes())
        for name,broken in [('goods','z\ttest:metal\tAtlasCopperIngot'),('blocks','test:metal\t?'),('defs','TileGranite\tp')]:
            f=self.folder/('atlas-'+name+'.tsv')
            initial=f.read_bytes()
            f.write_bytes(initial+b'\n'+broken.encode())
            with self.assertRaises(ValueError):parse(self.folder)
            f.write_bytes(initial)
if __name__=='__main__':unittest.main()
