#!/usr/bin/env python3
"""Reachability over the TolbaPrint tree at c09367b. Run inside a clone: python3 reachability-c09367b.py [--json out.json]
Prints, per language, the nodes nothing reaches from the roots, and writes the full result as JSON.
It tells you where to look. It never decides a row. Direction of error: a name that appears anywhere in a
node's body (strings, type positions, same-named members of other types) counts as a link, so reachability is
over-counted and unreached code is under-counted. A node it reports unreached is safe to read; a node it
leaves alone is NOT shown to work.
Kotlin: nodes = top-level class/object/interface/typealias in app/src/main/**/*.kt. Roots = every node in a file whose
        name ends Activity|Application|Service|Receiver|Worker|Provider .kt. Cannot see reflection, string-name calls,
        XML/manifest wiring, JNI callers by name, or anything resolved at runtime.
Rust:   nodes = fn, struct, enum, trait, const, static, type (any depth, by name) in native/**/src/**/*.rs with
        #[cfg(test)] modules removed. Roots = every fn marked #[no_mangle] (the JNI exports) and every `pub` item in lib.rs.
        Same-named methods of different types are ONE node (over-links). Cannot see macros, trait dispatch by type,
        or whether Kotlin ever calls a given export.
Dart:   nodes = class, mixin, enum, extension, typedef, and top-level functions in flutter_ui/lib/**/*.dart. Roots = main().
        Cannot see generated code, routes resolved by string, reflection, or platform-channel handlers by string name.
"""
import re,subprocess,json,sys,collections
def ls(p): return [f for f in subprocess.run(['git','ls-files',p],capture_output=True,text=True).stdout.split('\n') if f]
def read(f): return open(f,encoding='utf8',errors='ignore').read()
TOK=re.compile(r'[A-Za-z_]\w*')
def graph(nodes,roots):
    names=set(nodes); edges=collections.defaultdict(set)
    for n,lst in nodes.items():
        for f,b in lst: edges[n]|=(set(TOK.findall(b))&names)-{n}
    seen=set(roots); st=list(roots)
    while st:
        x=st.pop()
        for y in edges[x]:
            if y not in seen: seen.add(y); st.append(y)
    return names,seen,edges
def strip_lines(b,pat): return re.sub(pat,'',b,flags=re.M)
def kotlin():
    files=[f for f in ls('app/src/main') if f.endswith('.kt')]
    decl=re.compile(r'^(?:(?:public|internal|private|data|sealed|enum|abstract|open|annotation|inline|value|fun interface)\s+)*(class|object|interface|typealias)\s+(?:<[^>]*>\s*)?([A-Za-z_]\w*)')
    nodes={}
    for f in files:
        cur=None; buf=[]
        def fl():
            if cur: nodes.setdefault(cur,[]).append((f,strip_lines('\n'.join(buf),r'^\s*(//|/\*|\*).*$')))
        for ln in read(f).split('\n'):
            m=decl.match(ln)
            if m: fl(); cur=m.group(2); buf=[ln]
            else: buf.append(ln)
        fl()
    roots={n for n,l in nodes.items() if any(re.search(r'(Activity|Application|Service|Receiver|Worker|Provider)\w*\.kt$',f) for f,_ in l)}
    return graph(nodes,roots)
def rust():
    files=[f for f in ls('native') if f.endswith('.rs') and '/src/' in f]
    nodes={}; roots=set()
    decl=re.compile(r'^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+|unsafe\s+|const\s+|extern\s+"[^"]*"\s+)*(fn|struct|enum|trait|const|static|type)\s+([A-Za-z_]\w*)')
    for f in files:
        src=read(f)
        # drop #[cfg(test)] mod blocks by brace matching
        while True:
            m=re.search(r'#\[cfg\(test\)\]\s*(?:pub\s+)?mod\s+\w+\s*\{',src)
            if not m: break
            i=m.end(); d=1
            while i<len(src) and d: d+= (src[i]=='{')-(src[i]=='}'); i+=1
            src=src[:m.start()]+src[i:]
        src=strip_lines(src,r'^\s*//.*$')
        lines=src.split('\n'); cur=None; buf=[]; pend_root=False
        def fl():
            if cur: nodes.setdefault(cur,[]).append((f,'\n'.join(buf)))
        for ln in lines:
            if '#[no_mangle]' in ln: pend_root=True
            m=decl.match(ln)
            if m:
                fl(); cur=m.group(2); buf=[ln]
                if pend_root: roots.add(cur); pend_root=False
                if f.endswith('src/lib.rs') and re.match(r'\s*pub\b',ln): roots.add(cur)
            else: buf.append(ln)
        fl()
    return graph(nodes,roots)
def dart():
    files=[f for f in ls('flutter_ui/lib') if f.endswith('.dart')]
    decl=re.compile(r'^(?:abstract\s+|final\s+|base\s+|sealed\s+)*(class|mixin|enum|extension|typedef)\s+([A-Za-z_]\w*)|^(?:Future<[^>]*>|Future|void|int|bool|String|double|Widget|[A-Z]\w*(?:<[^>]*>)?\??)\s+([a-z_]\w*)\s*\(')
    nodes={}
    for f in files:
        cur=None; buf=[]
        def fl():
            if cur: nodes.setdefault(cur,[]).append((f,strip_lines('\n'.join(buf),r'^\s*//.*$')))
        for ln in read(f).split('\n'):
            m=decl.match(ln)
            if m: fl(); cur=m.group(2) or m.group(3); buf=[ln]
            else: buf.append(ln)
        fl()
    roots={'main'} if 'main' in nodes else set()
    return graph(nodes,roots)
def kotlin_cross():
    """Kotlin nodes that nothing in app/src/main reaches AND that flutter_ui/lib never names.

    The Kotlin pass alone only sees Kotlin callers, so a class the Dart side drives
    through the bridge (by name, as a string argument) looks dead when it is not.
    This pass is the over-approximating counterpart: a Kotlin name that appears
    anywhere in flutter_ui/lib counts as reached, so a name reported here has no
    caller on either side. It cannot see reflection, JNI, or a name built at run
    time, and it counts a mention in a comment or a string, so it under-reports
    dead code rather than over-reporting it.
    """
    names,seen,_=kotlin()
    dart_text='\n'.join(read(f) for f in ls('flutter_ui/lib') if f.endswith('.dart'))
    dart_names=set(re.findall(r'[A-Za-z_]\w*',dart_text))
    dead=sorted(n for n in names-seen if n not in dart_names)
    return names,seen,dead

if __name__=='__main__':
    out={}
    for name,fn in (('kotlin',kotlin),('rust',rust),('dart',dart)):
        names,seen,_=fn(); out[name]={'nodes':len(names),'reached':len(seen&names),'unreached':sorted(names-seen)}
        print(name,'nodes',len(names),'reached',len(seen&names),'unreached',len(names-seen))
    kn,ks,dead=kotlin_cross()
    out['kotlin_cross']={'nodes':len(kn),'reached':len(ks&kn),'unreached_both_sides':dead}
    print('kotlin_cross nodes',len(kn),'reached',len(ks&kn),'unreached on both sides',len(dead))
    for n in dead: print('  dead:',n)
    if '--json' in sys.argv: json.dump(out,open(sys.argv[sys.argv.index('--json')+1],'w'),ensure_ascii=False,indent=1)
