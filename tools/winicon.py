"""Gives a Windows program an icon: winicon.py in.exe icon.ico out.exe"""
import sys, struct, shutil, lief
try:
    pe = lief.PE.parse(sys.argv[1])
    ico = open(sys.argv[2], 'rb').read(); n = struct.unpack_from('<HHH', ico)[2]
    root = pe.resources if pe.has_resources else lief.PE.ResourceDirectory()
    for c in [c for c in root.childs if c.id in (3, 14)]: root.delete_child(c)
    def folder(i):
        d = lief.PE.ResourceDirectory(); d.id = i; return d
    def leaf(b):
        d = lief.PE.ResourceData(list(b), 0); d.id = 1033; return d
    def put(up, node): return up.add_child(node) if hasattr(up, 'add_child') else up.add_directory_node(node) if isinstance(node, lief.PE.ResourceDirectory) else up.add_data_node(node)
    icons = folder(3); entry = struct.pack('<HHH', 0, 1, n)
    for i in range(n):
        w, h, cc, r, pl, bits, size, off = struct.unpack_from('<BBBBHHII', ico, 6 + 16 * i)
        d = folder(i + 1); put(d, leaf(ico[off:off + size])); put(icons, d)
        entry += struct.pack('<BBBBHHIH', w, h, cc, r, pl or 1, bits, size, i + 1)
    group = folder(14); g = folder(1); put(g, leaf(entry)); put(group, g)
    put(root, icons); put(root, group)
    if not pe.has_resources: pe.set_resources(root)
    cfg = lief.PE.Builder.config_t(); cfg.resources = True; cfg.force_relocating = False
    pe.write(sys.argv[3], cfg)
    t = lief.PE.parse(sys.argv[3]); print('icon set', [c.id for c in t.resources.childs])
except Exception as e:
    print('no icon:', repr(e)); shutil.copy(sys.argv[1], sys.argv[3])
