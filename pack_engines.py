"""Packs the yt-dlp and gallery-dl versions installed on this PC into the app."""
import os, zipfile, yt_dlp, gallery_dl
from yt_dlp.version import __version__ as V
site = os.path.dirname(os.path.dirname(yt_dlp.__file__)); out = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'app/src/main')
def pack(dst, pkgs, main, shebang=b''):
    with open(dst, 'wb') as f:
        f.write(shebang)
        with zipfile.ZipFile(f, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            z.writestr('__main__.py', main)
            for p in pkgs:
                for r, d, fs in os.walk(os.path.join(site, p)):
                    d[:] = [x for x in d if x not in ('__pycache__', '__pyinstaller')]
                    for n in fs:
                        if n.endswith(('.pyc', '.pyd', '.so', '.pyi')): continue
                        full = os.path.join(r, n); z.write(full, os.path.relpath(full, site).replace(os.sep, '/'))
    print(dst, os.path.getsize(dst) // 1024, 'KB')
pack(out + '/res/raw/ytdlp', ['yt_dlp', 'yt_dlp_ejs'], 'import yt_dlp\nyt_dlp.main()\n', b'#!/usr/bin/env python3\n')
pack(out + '/assets/gallerydl.zip', ['gallery_dl', 'requests', 'urllib3', 'certifi', 'idna', 'charset_normalizer'], 'import sys\nimport gallery_dl\nsys.exit(gallery_dl.main())\n')
open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'engine.properties'), 'w').write(f'ytdlp={V}\ngallerydl={gallery_dl.__version__}\n')
