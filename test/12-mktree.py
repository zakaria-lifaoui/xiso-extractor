import os, random, sys
root, nfiles, bigmb = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
random.seed(42)
os.makedirs(root, exist_ok=True)
# default.xex at root
with open(os.path.join(root, 'default.xex'), 'wb') as f:
    f.write(b'XEX2' + os.urandom(200000))
with open(os.path.join(root, 'readme.txt'), 'w') as f:
    f.write('test iso for xiso extractor\n')
dirs = ['content', 'content/levels', 'media', 'media/audio', 'media/video', 'data/pak/sub1', 'data/pak/sub2']
for d in dirs:
    os.makedirs(os.path.join(root, d), exist_ok=True)
for i in range(nfiles):
    d = random.choice(dirs)
    p = os.path.join(root, d, 'file%04d.dat' % i)
    with open(p, 'wb') as f:
        f.write(os.urandom(random.randint(1, 20000)))
for i in range(bigmb):
    p = os.path.join(root, 'media', 'big%d.bin' % i)
    with open(p, 'wb') as f:
        remaining = 64 * 1024 * 1024
        while remaining > 0:
            chunk = os.urandom(min(4 * 1024 * 1024, remaining))
            f.write(chunk)
            remaining -= len(chunk)
# many tiny files to stress directory padding (>140 entries per dir to force sector pad entries)
for i in range(300):
    with open(os.path.join(root, 'data', 'tiny%04d.txt' % i), 'w') as f:
        f.write('x' * random.randint(1, 50))
print('tree ready:', root)
