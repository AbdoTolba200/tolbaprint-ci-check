from pathlib import Path
p = Path('app/src/main/java/com/mtolba/printerhubpro/MainActivity.kt')
text = p.read_text(encoding='utf-8')
for chars, name in [('{','curly'), ('(','paren'), ('[','bracket')]:
    openers = { '{':'}', '(':')', '[':']' }
    stack=[]
    errors=[]
    for i,ch in enumerate(text,1):
        if ch == chars:
            stack.append(i)
        elif ch == openers[chars]:
            if stack:
                stack.pop()
            else:
                errors.append(('extra', ch, i))
    if errors:
        print(name, 'errors', errors[:5])
    elif stack:
        print(name, 'unmatched', stack[:5], 'count', len(stack))
    else:
        print(name, 'balanced')
