from pathlib import Path

path = Path('app/src/main/java/com/mtolba/printerhubpro/MainActivity.kt')
text = path.read_text(encoding='utf-8', errors='ignore')
lines = text.splitlines()
start = 393
count = 0
for idx in range(start, len(lines)):
    line = lines[idx]
    for c in line:
        if c == '{':
            count += 1
        elif c == '}':
            count -= 1
    if count == 0:
        print('setContent closes at line', idx + 1)
        break
else:
    print('No matching close found, final count', count)
