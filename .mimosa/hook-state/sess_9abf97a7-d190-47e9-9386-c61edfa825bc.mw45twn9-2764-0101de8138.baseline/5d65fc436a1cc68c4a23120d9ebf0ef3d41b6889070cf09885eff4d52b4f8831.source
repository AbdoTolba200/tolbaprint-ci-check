from pathlib import Path
p = Path('app/src/main/java/com/mtolba/printerhubpro/MainActivity.kt')
text = p.read_text(encoding='utf-8')
stack = []
errors = []
for i, ch in enumerate(text, start=1):
    if ch == '{':
        stack.append(i)
    elif ch == '}':
        if stack:
            stack.pop()
        else:
            errors.append(('extra_close', i))
if errors:
    for kind, pos in errors:
        print(kind, pos)
elif stack:
    print('unmatched_open', stack[:10], 'count', len(stack))
else:
    print('balanced')
