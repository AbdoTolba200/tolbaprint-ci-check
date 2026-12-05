from pathlib import Path
from PIL import Image, ImageDraw

folder = Path('_rendered_spec')
pages = sorted(folder.glob('qa-*.png'))
for start in range(0, len(pages), 12):
    batch = pages[start:start+12]
    thumbs = []
    for p in batch:
        im = Image.open(p).convert('RGB')
        im.thumbnail((245, 340))
        thumbs.append((p.name, im.copy()))
    canvas = Image.new('RGB', (4*270, 3*375), 'white')
    d = ImageDraw.Draw(canvas)
    for i, (name, im) in enumerate(thumbs):
        x = (i % 4)*270 + 12
        y = (i // 4)*375 + 22
        d.text((x, y-18), name, fill='black')
        canvas.paste(im, (x, y))
    canvas.save(folder / f'contact-{start//12+1}.png')
