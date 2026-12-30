#!/usr/bin/env python3
"""Generates the Java FFM bindings from the UNIGINE C++ SDK headers.

  generate.py --sdk <project dir with include/ and bin/> --out src/generated/java

Two sources of truth, neither of them hand-written:
  * libclang    - declarations and Itanium-mangled names, cross-checked against `nm` of libUnigine;
  * g++ (probe) - sizes, field offsets, by-value passing rules and vtable slots.
"""
import argparse, collections, glob, json, os, re, shutil, subprocess, sys, tempfile, struct
from clang.cindex import Index, TranslationUnit, CursorKind as CK, TypeKind as TK, AccessSpecifier as AS

ap = argparse.ArgumentParser()
ap.add_argument('--sdk', required=True)
ap.add_argument('--out', required=True)
ap.add_argument('--lib', default='libUnigine_double_x64.so')
ap.add_argument('--report', default=None)
ap.add_argument('--release', default=None, help='SDK release shown in messages, e.g. 2.22.0.2; the headers do not state hotfix numbers')
opt = ap.parse_args()
INC, LIB = opt.sdk + '/include', opt.sdk + '/bin/' + opt.lib
DEFS = ['-std=c++17', '-D_LINUX', '-DNDEBUG', '-DUNIGINE_DOUBLE=1', '-msse4.2', '-I' + INC]
PKG = 'org.unigine'

# ---------------------------------------------------------------- value types
def vec(n, k): return ('vec', k, 'xyzw'[:n])
MATH = collections.OrderedDict()
for n in (2, 3, 4):
    MATH[f'vec{n}'] = (f'Vec{n}f', 'float', list('xyzw'[:n]))
    MATH[f'dvec{n}'] = (f'Vec{n}d', 'double', list('xyzw'[:n]))
    MATH[f'ivec{n}'] = (f'Vec{n}i', 'int', list('xyzw'[:n]))
MATH['quat'] = ('Quat', 'float', list('xyzw'))
MATH['mat3'] = ('Mat3f', 'float', [f'm{r}{c}' for c in range(3) for r in range(3)])
MATH['mat4'] = ('Mat4f', 'float', [f'm{r}{c}' for c in range(4) for r in range(4)])
MATH['dmat4'] = ('Mat4d', 'double', [f'm{r}{c}' for c in range(4) for r in range(3)])
BOUNDS = {
    'BoundBox': ('BoundBoxf', [('Vec3f', 'minimum'), ('Vec3f', 'maximum')]),
    'WorldBoundBox': ('BoundBoxd', [('Vec3d', 'minimum'), ('Vec3d', 'maximum')]),
    'BoundSphere': ('BoundSpheref', [('Vec3f', 'center'), ('float', 'radius')]),
    'WorldBoundSphere': ('BoundSphered', [('Vec3d', 'center'), ('double', 'radius')]),
}
JAVA_MATH = {'Unigine::Math::' + k: v[0] for k, v in list(MATH.items()) + list(BOUNDS.items())}
VALUE = dict(JAVA_MATH)
VALUE.update({'Unigine::UGUID': 'UGUID', 'Unigine::Variable': 'Variable', 'Unigine::String': 'String',
              'Unigine::Image::Pixel': 'Pixel'})
RENAME = {'Object': 'SceneObject', 'Engine': 'EngineApi'}      # Unigine::Object would hide java.lang.Object
SKIP_CLASSES = {'String', 'Variable', 'UGUID', 'APIInterface', 'UnigineBaseObject', 'Memory', 'Thread',
                'EventConnection', 'Interpreter'}
PRIM = {TK.BOOL: ('boolean', 'Z'), TK.INT: ('int', 'I'), TK.UINT: ('int', 'I'), TK.LONG: ('long', 'J'),
        TK.ULONG: ('long', 'J'), TK.LONGLONG: ('long', 'J'), TK.ULONGLONG: ('long', 'J'),
        TK.FLOAT: ('float', 'F'), TK.DOUBLE: ('double', 'D'), TK.SHORT: ('short', 'S'), TK.USHORT: ('short', 'S'),
        TK.CHAR_S: ('byte', 'B'), TK.SCHAR: ('byte', 'B'), TK.UCHAR: ('byte', 'B')}
BOX = {'boolean': 'Boolean', 'int': 'Integer', 'long': 'Long', 'float': 'Float', 'double': 'Double',
       'short': 'Short', 'byte': 'Byte'}
KEYWORDS = set('''abstract assert boolean break byte case catch char class const continue default do double else enum
extends final finally float for goto if implements import instanceof int interface long native new package private
protected public return short static strictfp super switch synchronized this throw throws transient try void volatile
while true false null var record yield s r self ignored result t'''.split())
OBJECT_METHODS = {('getClass', ''), ('notify', ''), ('notifyAll', ''), ('wait', ''), ('wait', 'long'), ('wait', 'long,int'),
                  ('toString', ''), ('hashCode', ''), ('finalize', ''),
                  # final methods of NativeObject
                  ('release', ''), ('address', ''), ('isDeleted', ''), ('isOwner', ''), ('deleteLater', ''), ('deleteForce', '')}

# ---------------------------------------------------------------- parse
def gcc_dirs():
    e = subprocess.run(['g++', '-E', '-x', 'c++', '-', '-v'], input='', capture_output=True, text=True).stderr
    return [l.strip() for l in e.split('search starts here:')[-1].split('End of')[0].splitlines() if l.strip()]

HEADERS = sorted(os.path.basename(h) for h in glob.glob(INC + '/*.h'))
SRC = ''.join(f'#include <{h}>\n' for h in HEADERS)

def parse():
    args = ['-x', 'c++', '-nostdinc', '-nostdinc++'] + DEFS + [x for d in gcc_dirs() for x in ('-isystem', d)]
    tu = Index.create().parse('all.cpp', args=args, unsaved_files=[('all.cpp', SRC)],
                              options=TranslationUnit.PARSE_SKIP_FUNCTION_BODIES)
    bad = [d for d in tu.diagnostics if d.severity >= 3 and 'definition of builtin function' not in d.spelling]
    if bad: sys.exit('header parse errors:\n' + '\n'.join(map(str, bad[:20])))
    return tu

def qual(c):
    p = []
    while c and c.kind != CK.TRANSLATION_UNIT:
        p.append(c.spelling); c = c.semantic_parent
    return '::'.join(reversed(p))

SYMS = {l.split()[2].split('@')[0] for l in
        subprocess.run(['nm', '-D', '--defined-only', LIB], capture_output=True, text=True, check=True).stdout.splitlines()}
tu = parse()
classes, enums, free = collections.OrderedDict(), collections.OrderedDict(), collections.defaultdict(list)

def walk(c):
    for k in c.get_children():
        f = k.location.file
        if not f or not f.name.startswith(INC): continue
        if k.kind == CK.NAMESPACE: walk(k)
        elif k.kind in (CK.CLASS_DECL, CK.STRUCT_DECL) and k.is_definition():
            classes[qual(k)] = k; walk(k)
        elif k.kind == CK.ENUM_DECL and k.is_definition(): enums[qual(k)] = k
        elif k.kind == CK.FUNCTION_DECL and k.mangled_name in SYMS: free[qual(k.semantic_parent)].append(k)
walk(tu.cursor)

def base_of(q):
    for b in classes[q].get_children():
        if b.kind == CK.CXX_BASE_SPECIFIER: return qual(b.type.get_canonical().get_declaration())
    return None
def ancestors(q):
    while q in classes and (q := base_of(q)): yield q
API = {q for q in classes if q.count('::') == 1 and 'Unigine::APIInterface' in ancestors(q)}

# ---------------------------------------------------------------- ABI probe
def probe(vmethods):
    ns = 'Unigine::Math::'
    L = [SRC, '#include <cstdio>\n#include <cstring>\nusing namespace Unigine; using namespace Unigine::Math;',
         'template<class T> constexpr bool regs(){return std::is_trivially_copy_constructible<T>::value&&'
         'std::is_trivially_destructible<T>::value&&sizeof(T)<=16;}',
         'template<class M> long slot(M m){long v[2];static_assert(sizeof m==16,"");memcpy(v,&m,16);return (v[0]&1)&&v[1]==0?(v[0]-1)/8:-1;}',
         'int main(){printf("{");']
    P = lambda k, e: L.append(f'printf("\\"{k}\\":%ld,",(long)({e}));')
    for q in list(JAVA_MATH) + ['Unigine::UGUID', 'Unigine::Variable', 'Unigine::String', 'Unigine::StringStack<>',
                                'Unigine::Image::Pixel', 'Unigine::Vector<int>', 'Unigine::Ptr<Unigine::Node>',
                                'Unigine::SystemLogic', 'Unigine::WorldLogic']:
        P(f'size.{q}', f'sizeof({q})'); P(f'align.{q}', f'alignof({q})'); P(f'regs.{q}', f'regs<{q}>()')
    for k, (_, _, fs) in MATH.items():
        for f in fs: P(f'off.{ns}{k}.{f}', f'offsetof({k},{f})')
    for k, (_, fs) in BOUNDS.items():
        for _, f in fs: P(f'off.{ns}{k}.{f}', f'offsetof({k},{f})')
    for c, fs in {'APIInterface': 'obj counter deleted_mutex owner is_deleted', 'UnigineBaseObject': 'deleted_later_id',
                  'String': 'length data stack_data', 'Vector<int>': 'data length capacity',
                  'CallbackBase': 'connection'}.items():
        for f in fs.split(): P(f'off.Unigine::{c}.{f}', f'offsetof({c.replace("<int>", "<int>")},{f})')
    L.append('{String t; memset((void*)&t,0,sizeof t); t.dynamic=1; unsigned w; memcpy(&w,(char*)&t+4,4);'); P('string.dynamicMask', 'w'); L.append('}')
    for n, e in {'UnigineBaseObject.delete_safe': '&UnigineBaseObject::delete_safe',
                 'EventBase.append': '&EventBase::append',
                 'EventBase.setEnabled': '&EventBase::setEnabled', 'EventBase.isEnabled': '&EventBase::isEnabled',
                 'EventBase.removeCallback': 'static_cast<bool(EventBase::*)(CallbackBase*)>(&EventBase::remove)',
                 'CallbackBase.run': 'static_cast<void(CallbackBase::*)()>(&CallbackBase::run)',
                 'CallbackBase.getHash': '&CallbackBase::getHash', 'CallbackBase.get_arity': '&CallbackBase::get_arity',
                 'CallbackBase1.run': 'static_cast<void(CallbackBase1<int>::*)(int)>(&CallbackBase1<int>::run)'}.items():
        P('slot.' + n, f'slot({e})')
    for c, ms in {'SystemLogic': 'init shutdown update postUpdate',
                  'WorldLogic': 'init shutdown updateAsyncThread updateSyncThread update postUpdate updatePhysics swap'}.items():
        for m in ms.split(): P(f'slot.{c}.{m}', f'slot(&{c}::{m})')
    for key, expr in vmethods: P(key, expr)
    L.append('printf("\\"end\\":0}");}')
    with tempfile.TemporaryDirectory() as d:
        open(d + '/p.cpp', 'w').write('\n'.join(L))
        # -fno-access-control: the probe has to see private fields.
        subprocess.run(['g++', '-O0', '-w', '-fno-access-control', '-Wno-invalid-offsetof'] + DEFS +
                       [d + '/p.cpp', '-o', d + '/p', LIB, '-Wl,-rpath,' + os.path.dirname(os.path.abspath(LIB)),
                        '-Wl,--allow-shlib-undefined'], check=True)
        return json.loads(subprocess.run([d + '/p'], capture_output=True, text=True, check=True).stdout)

ENGINE = 'Unigine::Engine'
vm = []
for m in classes[ENGINE].get_children():
    if m.kind == CK.CXX_METHOD and m.is_virtual_method() and m.access_specifier == AS.PUBLIC:
        a = ','.join(x.type.get_canonical().spelling for x in m.get_arguments())
        cv = ' const' if m.is_const_method() else ''
        vm.append(('slot.' + m.mangled_name,
                   f'slot(static_cast<{m.result_type.get_canonical().spelling}(Engine::*)({a}){cv}>(&Engine::{m.spelling}))'))
abi = probe(vm)
assert abi['off.Unigine::CallbackBase.connection'] == 8

# ---------------------------------------------------------------- type mapping
class Unsupported(Exception): pass
def jname(q):
    parts = q.split('::')[1:]
    parts = [RENAME.get(parts[0], parts[0])] + parts[1:]
    return '.'.join(p for p in parts if p != 'Math')

used_enums = set()
def targs(t): return [t.get_template_argument_type(i) for i in range(t.get_num_template_arguments())]
def strip(q): return re.sub(r'<.*', '', q)

class V:
    """A mapped type: j = Java type, k = kind, codec = Java Codec expression, q = C++ value type name."""
    def __init__(s, j, k, codec=None, q=None, ch='A'): s.j, s.k, s.codec, s.q, s.ch = j, k, codec, q, ch
    @property
    def box(s): return BOX.get(s.j, s.j)

def value(t):
    """Maps a C++ value type (element, referenced or by-value)."""
    t = t.get_canonical()
    if t.kind in PRIM:
        j, ch = PRIM[t.kind]; return V(j, 'prim', 'Codec.' + j.upper(), ch=ch)
    if t.kind == TK.ENUM:
        q = qual(t.get_declaration())
        if q not in enums or not enums[q].spelling or 'unnamed' in q: raise Unsupported('enum ' + q)
        p = enums[q].semantic_parent
        if p.kind != CK.NAMESPACE and qual(p) not in emitted: raise Unsupported('enum of unbound class ' + q)
        used_enums.add(q); return V(jname(q), 'enum', jname(q) + '.CODEC', ch='I')
    if t.kind == TK.RECORD:
        d = t.get_declaration(); q = qual(d)
        if q == 'Unigine::Ptr':
            e = targs(t)[0].get_canonical(); eq = qual(e.get_declaration())
            if eq == 'Unigine::APIInterface': return V('NativeObject', 'obj', 'NativeObject.codec()', q='ptr')
            if eq not in API: raise Unsupported('Ptr<' + eq + '>')
            return V(jname(eq), 'obj', 'NativeObject.codec()', q='ptr')
        if q in VALUE: return V(VALUE[q], 'value', VALUE[q] + '.CODEC' if q != 'Unigine::String' else 'Codec.STRING', q=q)
        if q == 'Unigine::StringStack': return V('String', 'value', 'Codec.STRING', q='Unigine::StringStack<>')
        if q == 'Unigine::Vector':
            e = value(targs(t)[0])
            if e.k == 'list': raise Unsupported('nested vector')
            return V(f'List<{e.box}>', 'list', e.codec, q='Unigine::Vector<int>')
        raise Unsupported(t.spelling)
    if t.kind == TK.POINTER: return pointer(t)
    raise Unsupported(t.spelling)

def pointer(t):
    p = t.get_pointee().get_canonical()
    if p.kind == TK.CHAR_S and p.is_const_qualified(): return V('String', 'cstr', 'Codec.CSTRING')
    if p.kind == TK.FUNCTIONPROTO: raise Unsupported('function pointer')
    if '__va_list' in p.spelling: raise Unsupported('va_list')
    if p.kind == TK.RECORD:
        q = qual(p.get_declaration())
        if re.fullmatch(r'Unigine::CallbackBase\d?', q):
            args = [event_arg(a) for a in targs(p)] if q[-1].isdigit() else []
            return V(listener(args), 'callback', ', '.join(a[1] for a in args))
    return V('MemorySegment', 'raw', 'Codec.ADDRESS')

def event_arg(t):
    c = t.get_canonical()
    if c.kind == TK.LVALUEREFERENCE:
        v = value(c.get_pointee()); return v.box, f'EventArg.byRef({v.codec})'
    v = value(c)
    if v.k in ('value', 'obj', 'list'):
        if v.k == 'value' and abi.get('regs.' + v.q): raise Unsupported('small struct callback argument')
        return v.box, f'EventArg.byRef({v.codec})'
    return v.box, f'EventArg.byValue({v.codec})'
def listener(args):
    if len(args) > 5: raise Unsupported('callback arity')
    return 'Runnable' if not args else f'Listener{len(args)}<' + ', '.join(a[0] for a in args) + '>'

class P:
    """One parameter: Java type, native char, setup statement, argument expression, completion statement."""
    def __init__(s, j, ch, arg, pre='', post=''): s.j, s.ch, s.arg, s.pre, s.post = j, ch, arg, pre, post

def param(t, n):
    c = t.get_canonical()
    if c.kind == TK.RVALUEREFERENCE: raise Unsupported('rvalue reference')
    if c.kind == TK.LVALUEREFERENCE:
        e = c.get_pointee(); const = e.is_const_qualified(); v = value(e)
        if const:
            if v.k == 'prim' or v.k == 'enum' or v.k == 'raw': return P(v.j, 'A', f's.in({v.codec}, {n})')
            if v.k == 'obj': return P(v.j, 'A', f's.cell({n})')
            if v.k == 'list': return P(v.j, 'A', f's.list({v.codec}, {n})')
            if v.k in ('value', 'cstr'): return P(v.j, 'A', f's.in({v.codec}, {n})')
        if v.k == 'list': return P(v.j, 'A', f'{n}_', f'MemorySegment {n}_ = s.inoutList({v.codec}, {n});', f's.finishList({v.codec}, {n}_, {n});')
        if v.k == 'callback': raise Unsupported(t.spelling)
        return P(f'Ref<{v.box}>', 'A', f'{n}_', f'MemorySegment {n}_ = s.inout({v.codec}, {n});', f's.finish({v.codec}, {n}_, {n});')
    v = value(c)
    if v.k == 'prim': return P(v.j, v.ch, n)
    if v.k == 'enum': return P(v.j, 'I', f'{n}.value()')
    if v.k == 'cstr': return P('String', 'A', f's.utf8({n})')
    if v.k == 'raw': return P('MemorySegment', 'A', f'Native.nn({n})')
    if v.k == 'callback': return P(v.j, 'A', f'NativeCallback.create({n}{", " if v.codec else ""}{v.codec})')
    if v.k in ('obj', 'value'):      # by value: non-trivial classes travel as a pointer to a caller-owned temporary
        if v.k == 'value' and abi['regs.' + v.q]: raise Unsupported('small struct by value')
        if v.k == 'value' and v.q != 'Unigine::Variable': raise Unsupported('struct by value ' + v.q)
        return P(v.j, 'A', f'{n}_', f'MemorySegment {n}_ = s.temp({v.codec}, {n});', f'{v.codec}.destroy({n}_, 0);')
    raise Unsupported(t.spelling)

class R:
    def __init__(s, j, ch, style, codec=None, q=None): s.j, s.ch, s.style, s.codec, s.q = j, ch, style, codec, q
def result(t):
    c = t.get_canonical()
    if c.kind == TK.VOID: return R('void', 'V', 'void')
    if c.kind == TK.LVALUEREFERENCE:
        e = c.get_pointee().get_canonical()
        if qual(e.get_declaration()) == 'Unigine::Event':
            args = [event_arg(a) for a in targs(e)]
            if len(args) > 5: raise Unsupported('event arity')
            return R(f'Event{len(args)}' + ('<' + ', '.join(a[0] for a in args) + '>' if args else ''), 'A', 'event',
                     ', '.join(a[1] for a in args))
        v = value(e)
        if v.k == 'callback': raise Unsupported(t.spelling)
        return R(v.j, 'A', 'reflist' if v.k == 'list' else 'ref', v.codec)
    v = value(c)
    if v.k in ('prim', 'enum', 'cstr', 'raw'): return R(v.j, v.ch, v.k, v.codec)
    if v.k == 'obj': return R(v.j, 'A', 'sretobj')
    if v.k == 'list': return R(v.j, 'A', 'sretlist', v.codec)
    if v.k == 'value':
        if abi['regs.' + v.q]: return R(v.j, struct_code(v.q), 'regs', v.codec, v.q)
        return R(v.j, 'A', 'sret', v.codec, v.q)
    raise Unsupported(t.spelling)
def struct_code(q):
    if q == 'Unigine::Image::Pixel': return 'i4'
    _, k, f = MATH[q.split('::')[-1]] if q.split('::')[-1] in MATH else (0, 'float', 'xyzw')
    return {'float': 'f', 'double': 'd', 'int': 'i'}[k] + str(abi['size.' + q] // (8 if k == 'double' else 4))

# ---------------------------------------------------------------- emission
emitted = {q for q in API} | {ENGINE}
for q, c in classes.items():      # stateless singletons: Game, World, Render, Input...
    if q.count('::') == 1 and q not in emitted and q.split('::')[1] not in SKIP_CLASSES and \
            any(m.kind == CK.CXX_METHOD and m.is_static_method() and m.mangled_name in SYMS or
                m.kind == CK.ENUM_DECL and q == 'Unigine::AnimParams' for m in c.get_children()):
        emitted.add(q)
shapes, skipped, counts, renamed = {}, [], collections.Counter(), []

def default_of(a, j):
    toks = [t.spelling for t in a.get_tokens()]
    if '=' not in toks: return None
    e = ''.join(toks[toks.index('=') + 1:])
    if e in ('true', 'false') and j == 'boolean': return e
    if e in ('nullptr', '0', 'NULL') and j not in BOX and not is_enum_java(j): return f'({j}) null'
    if re.fullmatch(r'-?(\d+|0x[0-9a-fA-F]+)', e) and j in ('int', 'long', 'float', 'double'):
        return e + ('L' if j == 'long' else '')
    if re.fullmatch(r'-?\d*\.\d*f?', e) and j in ('float', 'double'): return e.rstrip('f') + ('f' if j == 'float' else '')
    if j == 'int' and re.fullmatch(r'[A-Za-z_][\w:]*', e):
        for x in a.walk_preorder():
            if x.kind == CK.DECL_REF_EXPR and x.referenced and x.referenced.kind == CK.ENUM_CONSTANT_DECL:
                return str(x.referenced.enum_value)
    if is_enum_java(j) and j != 'AnimParams.PARAM' and re.fullmatch(r'[\w:]+', e): return j + '.' + e.split('::')[-1]
    return None
def is_enum_java(j): return any(jname(q) == j for q in used_enums)

def erase(j): return re.sub(r'<.*>', '', j)
def shape(ret, ps):
    n = ret + '_' + ''.join(ps); shapes[n] = (ret, ps); return f'Shapes.{n}.H'
CARR = {'I': 'int', 'J': 'long', 'F': 'float', 'D': 'double', 'Z': 'boolean', 'B': 'byte', 'S': 'short', 'A': 'MemorySegment'}

def gen_method(m, cls, sigs, inherited, body, syms):
    st = m.kind == CK.FUNCTION_DECL or m.is_static_method()
    virt = cls == ENGINE and not st
    nm = m.spelling
    if nm.startswith('operator'): return
    try:
        r = result(m.result_type)
        names, ps = [], []
        for i, a in enumerate(m.get_arguments()):
            n = a.spelling or f'arg{i}'
            if n in KEYWORDS or n in names or n.endswith('_'): n += f'__{i}'
            names.append(n); ps.append(param(a.type, n))
    except Unsupported as e:
        skipped.append((m, str(e))); counts['skipped'] += 1; return
    args = list(m.get_arguments())
    def claim(name, js, ret, final):
        """Returns a usable Java name, or None when the overload is redundant."""
        for cand in (name, name + '_', name + '_' + '_'.join(erase(j).split('.')[-1] for j in js)):
            key = (cand, ','.join(map(erase, js)))
            if cand in KEYWORDS or key in OBJECT_METHODS: continue
            if key in sigs: 
                if not final: return None
                continue
            up = inherited.get(key)
            if up and (up[0] != st or not (up[1] == ret or java_sub(ret, up[1]))):
                if not final: return None
                continue
            sigs[key] = (st, ret); return cand
        return None
    js = [p.j for p in ps]
    key = (nm, ','.join(map(erase, js)))
    if key in sigs and sigs[key] == (st, r.j) and not st:
        counts['const-duplicates'] += 1; return            # const / non-const pair
    jn = claim(nm, js, r.j, True)
    if not jn: skipped.append((m, 'Java signature clash')); counts['skipped'] += 1; return
    if jn != nm: renamed.append(f'{cls}::{nm} -> {jn}')
    counts['bound'] += 1
    if not virt:
        idx = len(syms); syms.append(m.mangled_name)
    # native argument list
    chars, call = [], []
    if r.style.startswith('sret'): chars.append('A'); call.append('r')
    if not st: chars.append('A'); call.append('self' if virt else 'self()')
    for p in ps: chars.append(p.ch); call.append(p.arg)
    fn = f'Native.slot(self, {abi["slot." + m.mangled_name]})' if virt else f'F{idx}'
    pre_alloc = ', (SegmentAllocator) s' if r.style == 'regs' else ''
    inv = f'{shape(r.ch, chars)}.invokeExact({fn}{pre_alloc}{"".join(", " + c for c in call)})'
    cast = 'MemorySegment' if r.style == 'regs' or r.ch == 'A' else CARR.get(r.ch)
    B, post = [], [p.post for p in ps if p.post]
    if virt: B.append('MemorySegment self = self();')
    B += [p.pre for p in ps if p.pre]
    def ret(expr):
        if post: B.append(f'{r.j} result = {expr};'); B.extend(post); B.append('return result;')
        else: B.append(f'return {expr};')
    if r.style == 'void': B.append(inv + ';'); B.extend(post)
    elif r.style.startswith('sret'):
        size = {'sretobj': 8, 'sretlist': 16}.get(r.style) or abi['size.' + r.q]
        B.append(f'MemorySegment r = s.allocate({size}, 16);')
        B.append(f'MemorySegment ignored = (MemorySegment) {inv};')
        ret({'sretobj': f'({r.j}) NativeObject.adopt(r)', 'sretlist': f'Scratch.takeList({r.codec}, r)',
             'sret': f'Codec.take({r.codec}, r)'}[r.style])
    else:
        raw = f'({cast}) {inv}'
        ret({'prim': raw, 'enum': f'{r.j}.of({raw})', 'cstr': f'Native.string({raw})', 'raw': raw,
             'regs': f'{r.codec}.read({raw}, 0)', 'ref': f'Native.deref({r.codec}, {raw})',
             'reflist': f'Scratch.copyList({r.codec}, {raw})',
             'event': f'new Event{r.j[5:6]}{"<>" if "<" in r.j else ""}({raw}, {"null" if st else "this"}{", " if r.codec else ""}{r.codec or ""})'}[r.style])
    scratch = any(re.search(r'\bs\b', x) for x in B)
    mod = 'public static' if st else 'public'
    decl = ', '.join(f'{p.j} {n}' for p, n in zip(ps, names))
    cpp = re.sub(r'\s+', ' ', f'{m.result_type.spelling} {nm}({", ".join(a.type.spelling + " " + a.spelling for a in args)}){" const" if not st and m.is_const_method() else ""}')
    body.append(f'\n    /** {{@code {cpp}}} */\n    {mod} {r.j} {jn}({decl}) {{\n        try{" (Scratch s = Scratch.push())" if scratch else ""} {{\n' +
                ''.join(f'            {x}\n' for x in B) +
                '        } catch (Throwable t) {\n            throw Native.rethrow(t);\n        }' +
                ('' if st or virt else ' finally {\n            Reference.reachabilityFence(this);\n        }') + '\n    }\n')
    # overloads for trailing C++ default arguments
    pending.append((jn, names, ps, args, r, mod, st))

def java_sub(a, b):
    for q in API:
        if jname(q) == a: return b == 'NativeObject' or any(x in API and jname(x) == b for x in ancestors(q))
    return False

def gen_defaults(sigs, inherited, body):
    for jn, names, ps, args, r, mod, st in pending:
        n, fill = len(ps), []
        while n > 0:
            d = default_of(args[n - 1], ps[n - 1].j)
            if d is None: break
            fill.insert(0, d); n -= 1
            js = [p.j for p in ps[:n]]; key = (jn, ','.join(map(erase, js)))
            up = inherited.get(key)
            if key in sigs or key in OBJECT_METHODS or (up and (up[0] != st or not (up[1] == r.j or java_sub(r.j, up[1])))): continue
            sigs[key] = (st, r.j); counts['default overloads'] += 1
            decl = ', '.join(f'{p.j} {x}' for p, x in zip(ps[:n], names[:n]))
            body.append(f'\n    /** Uses the C++ default arguments: {{@code {", ".join(fill)}}}. */\n    {mod} {r.j} {jn}({decl}) {{\n        '
                        f'{"" if r.j == "void" else "return "}{jn}({", ".join(names[:n] + fill)});\n    }}\n')

IMPORTS = f'''import {PKG}.ffi.*;
import {PKG}.math.*;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.ref.Reference;
import java.util.List;
'''
HEAD = '// Generated by generator/generate.py from the UNIGINE SDK headers. Do not edit.\n'
shutil.rmtree(opt.out, ignore_errors=True)
def write(pkg, name, text):
    d = f'{opt.out}/{pkg.replace(".", "/")}'; os.makedirs(d, exist_ok=True)
    open(f'{d}/{name}.java', 'w').write(HEAD + f'package {pkg};\n\n' + text)

def enum_src(c, ind='    ', mod='public '):
    vals = [(k.spelling, k.enum_value) for k in c.get_children() if k.kind == CK.ENUM_CONSTANT_DECL]
    by = collections.OrderedDict()
    for n, v in vals: by.setdefault(v, []).append(n)
    boring = lambda n: bool(re.search(r'(_BEGIN|_END)$|^NUM_', n))
    main = {v: next((n for n in ns if not boring(n)), ns[0]) for v, ns in by.items()}
    alias = [(n, main[v]) for v, ns in by.items() for n in ns if n != main[v]]
    big = lambda v: v - (1 << 32) if v >= 1 << 31 else v
    if len(vals) > 1000:      # a Java enum initializer is limited to 64 KB of bytecode
        n = c.spelling
        return f'{ind}/** Too large for a Java enum: use {{@code {n}.of({n}.NAME)}}. */\n{ind}{mod}record {n}(int value) implements NativeEnum {{\n' + \
            ''.join(f'{ind}    public static final int {k} = {big(v)};\n' for k, v in vals) + \
            f'\n{ind}    public static final Codec<{n}> CODEC = Codec.ofEnum({n}::new);\n\n{ind}    public static {n} of(int value) {{ return new {n}(value); }}\n{ind}}}\n'
    s = f'{ind}{mod}enum {c.spelling} implements NativeEnum {{\n' + ',\n'.join(f'{ind}    {main[v]}({big(v)})' for v in by) + ';\n\n'
    s += ''.join(f'{ind}    public static final {c.spelling} {n} = {m};\n' for n, m in alias)
    return s + f'''
{ind}    private static final {c.spelling}[] VALUES = values();
{ind}    public static final Codec<{c.spelling}> CODEC = Codec.ofEnum({c.spelling}::of);
{ind}    private final int value;

{ind}    {c.spelling}(int value) {{ this.value = value; }}

{ind}    @Override public int value() {{ return value; }}

{ind}    public static {c.spelling} of(int value) {{ return NativeEnum.find(VALUES, value, "{qual(c)}"); }}
{ind}}}
'''
def constants(c):
    out = []
    for e in c.get_children():
        if e.kind == CK.ENUM_DECL and (not e.spelling or 'unnamed' in e.spelling) and e.access_specifier == AS.PUBLIC:
            out += [f'    public static final int {k.spelling} = {k.enum_value - (1 << 32) if k.enum_value >= 1 << 31 else k.enum_value};\n'
                    for k in e.get_children() if k.kind == CK.ENUM_CONSTANT_DECL and k.spelling not in KEYWORDS]
    return ''.join(out)

sigs_of = {}
order = sorted(emitted, key=lambda q: (len(list(ancestors(q))), q))     # bases first
for q in order:
    c, body, syms, pending = classes[q], [], [], []
    inherited = {}
    for a in reversed(list(ancestors(q))): inherited.update(sigs_of.get(a, {}))
    sigs = {}
    for m in c.get_children():
        if m.kind != CK.CXX_METHOD or m.access_specifier != AS.PUBLIC: continue
        if q == ENGINE and not m.is_static_method():
            if not m.is_virtual_method(): continue
            counts['engine virtuals'] += 1
        elif m.mangled_name not in SYMS: continue
        elif not m.is_static_method() and q not in API:
            skipped.append((m, 'instance method of a class outside the Ptr<> object model')); counts['skipped'] += 1; continue
        if q == ENGINE and m.spelling in ('get', 'init', 'shutdown', 'main', 'iterate', 'addSystemLogic', 'addWorldLogic',
                                          'removeSystemLogic', 'removeWorldLogic'): continue     # Engine.java
        counts['exported'] += 1
        gen_method(m, q, sigs, inherited, body, syms)
    gen_defaults(sigs, inherited, body)
    sigs_of[q] = sigs
    n = jname(q)
    nested = ''.join('\n' + enum_src(e) for e in c.get_children()
                     if e.kind == CK.ENUM_DECL and e.is_definition() and e.spelling and 'unnamed' not in e.spelling and e.access_specifier == AS.PUBLIC)
    fields = ''.join(f'    private static final MemorySegment F{i} = Native.symbol("{s}");\n' for i, s in enumerate(syms))
    if q in API:
        b = base_of(q); sup = 'NativeObject' if b == 'Unigine::APIInterface' else jname(b)
        head = f'public class {n} extends {sup} {{\n'; ctor = f'\n    protected {n}(long address) {{ super(address); }}\n\n    static {n} wrapNew(long address) {{ return new {n}(address); }}\n'
    elif q == ENGINE:
        head = f'public abstract class {n} {{\n'; ctor = '\n    EngineApi() {}\n\n    abstract MemorySegment self();\n'
    else: head = f'public final class {n} {{\n'; ctor = f'\n    private {n}() {{}}\n'
    write(PKG, n, IMPORTS + f'\n/** {{@code {q}}} */\n@SuppressWarnings("unused")\n' + head + constants(c) + fields + ctor + nested + ''.join(body) + '}\n')

for ns, fs in free.items():
    if ns.count('::') != 1: 
        for f in fs: skipped.append((f, 'free function')); 
        continue
    n = ns.split('::')[1]; body, syms, pending, sigs = [], [], [], {}
    for f in fs: counts['exported'] += 1; gen_method(f, ns, sigs, {}, body, syms)
    gen_defaults(sigs, {}, body)
    fields = ''.join(f'    private static final MemorySegment F{i} = Native.symbol("{s}");\n' for i, s in enumerate(syms))
    write(PKG, n, IMPORTS + f'\n/** Free functions of {{@code {ns}}}. */\n@SuppressWarnings("unused")\npublic final class {n} {{\n' + fields + f'\n    private {n}() {{}}\n' + ''.join(body) + '}\n')

for q in sorted(used_enums):
    c = enums[q]
    if c.semantic_parent.kind == CK.NAMESPACE:
        write(PKG, c.spelling, f'import {PKG}.ffi.*;\n\n/** {{@code {q}}} */\n' + enum_src(c, ind=''))

# vtable symbol -> wrapper factory, for exact runtime types
reg = ''.join(f'        r.add("_ZTVN7Unigine{len(q[9:])}{q[9:]}E", {jname(q)}::wrapNew);\n' for q in sorted(API)
              if f'_ZTVN7Unigine{len(q[9:])}{q[9:]}E' in SYMS)
write(PKG, 'Wrappers', f'import {PKG}.ffi.Native;\n\nfinal class Wrappers {{\n    private Wrappers() {{}}\n\n    static void register(NativeObject.Registry r) {{\n{reg}    }}\n}}\n')

# downcall shapes: one lazily linked handle per distinct native signature
LAY = {'I': 'JAVA_INT', 'J': 'JAVA_LONG', 'F': 'JAVA_FLOAT', 'D': 'JAVA_DOUBLE', 'Z': 'JAVA_BOOLEAN', 'B': 'JAVA_BYTE', 'S': 'JAVA_SHORT', 'A': 'ADDRESS'}
def lay(c):
    if c in LAY: return LAY[c]
    e = {'f': 'JAVA_FLOAT', 'i': 'JAVA_INT', 'd': 'JAVA_DOUBLE'}[c[0]]
    return 'MemoryLayout.structLayout(' + ', '.join([e] * int(c[1:])) + ')'
t = 'import java.lang.foreign.*;\nimport java.lang.invoke.MethodHandle;\nimport static java.lang.foreign.ValueLayout.*;\n\n/** One lazily linked downcall handle per distinct native signature. */\npublic final class Shapes {\n    private Shapes() {}\n'
for n, (r, ps) in sorted(shapes.items()):
    a = ', '.join(lay(p) for p in ps)
    fd = f'FunctionDescriptor.ofVoid({a})' if r == 'V' else f'FunctionDescriptor.of({lay(r)}{", " + a if a else ""})'
    t += f'\n    public static final class {n} {{ public static final MethodHandle H = Native.link({fd}); }}\n'
write(PKG + '.ffi', 'Shapes', t + '}\n')

# ABI constants
keys = {'OBJ': 'off.Unigine::APIInterface.obj', 'COUNTER': 'off.Unigine::APIInterface.counter', 'DELETED_MUTEX': 'off.Unigine::APIInterface.deleted_mutex',
        'OWNER': 'off.Unigine::APIInterface.owner', 'IS_DELETED': 'off.Unigine::APIInterface.is_deleted', 'DELETED_LATER_ID': 'off.Unigine::UnigineBaseObject.deleted_later_id',
        'STRING_SIZE': 'size.Unigine::String', 'STRING_LENGTH': 'off.Unigine::String.length', 'STRING_DATA': 'off.Unigine::String.data',
        'STRING_STACK': 'off.Unigine::String.stack_data', 'STRING_DYNAMIC': 'string.dynamicMask', 'VECTOR_SIZE': 'size.Unigine::Vector<int>',
        'VECTOR_LENGTH': 'off.Unigine::Vector<int>.length', 'VECTOR_CAPACITY': 'off.Unigine::Vector<int>.capacity', 'VARIABLE_SIZE': 'size.Unigine::Variable',
        'SLOT_DELETE_SAFE': 'slot.UnigineBaseObject.delete_safe', 'SLOT_EVENT_APPEND': 'slot.EventBase.append', 'SLOT_EVENT_REMOVE': 'slot.EventBase.removeCallback',
        'SLOT_EVENT_SET_ENABLED': 'slot.EventBase.setEnabled', 'SLOT_EVENT_IS_ENABLED': 'slot.EventBase.isEnabled',
        'SLOT_CALLBACK_RUN': 'slot.CallbackBase.run', 'SLOT_CALLBACK_HASH': 'slot.CallbackBase.getHash', 'SLOT_CALLBACK_ARITY': 'slot.CallbackBase.get_arity', 'SLOT_CALLBACK_RUN_N': 'slot.CallbackBase1.run',
        'SYSTEM_LOGIC_SIZE': 'size.Unigine::SystemLogic', 'WORLD_LOGIC_SIZE': 'size.Unigine::WorldLogic'}
assert abi['off.Unigine::Vector<int>.data'] == 0
for m in classes[ENGINE].get_children():
    if m.spelling in ('main', 'iterate', 'addSystemLogic', 'addWorldLogic', 'removeSystemLogic', 'removeWorldLogic'): keys['SLOT_Engine_' + m.spelling] = 'slot.' + m.mangled_name
keys.update({f'SLOT_{k.split(".")[1]}_{k.split(".")[2]}': k for k in abi if re.match(r'slot\.(System|World)Logic\.', k)})
t = '/** Layout facts measured by the C++ compiler (see generator/generate.py, probe). */\npublic final class Abi {\n    private Abi() {}\n\n'
for k, a in keys.items(): 
    assert abi[a] >= 0, a
    t += f'    public static final int {k} = {abi[a] - (1 << 32) if abi[a] >= 1 << 31 else abi[a]};\n'
ver = re.search(r'UNIGINE_VERSION "([^"]+)"', open(INC + '/UnigineVersion.h').read()).group(1)
def exported_symbols(path):
    '''Defined entries of .dynsym, counted like Native.exportedSymbols does.'''
    b = open(path, 'rb').read()
    shoff, (shentsize, shnum) = struct.unpack_from('<Q', b, 40)[0], struct.unpack_from('<HH', b, 58)
    for i in range(shnum):
        h = shoff + i * shentsize
        if struct.unpack_from('<I', b, h + 4)[0] == 11:
            off, size = struct.unpack_from('<QQ', b, h + 24)
            return sum(struct.unpack_from('<H', b, e + 6)[0] != 0 for e in range(off, off + size, 24))
    raise SystemExit('no .dynsym in ' + path)

initsym = next(f.mangled_name for f in free['Unigine'] if f.spelling == 'Engine_internal_init' and 'wchar_t' not in f.type.spelling)
t += f'    public static final String ENGINE_VERSION = "{ver}";\n    /** The SDK release, for messages: hotfix releases do not change ENGINE_VERSION. */\n    public static final String SDK_RELEASE = "{opt.release or ver}";\n    /** Number of symbols the library exports. Tells SDK releases with the same ENGINE_VERSION apart. */\n    public static final int EXPORTED_SYMBOLS = {exported_symbols(LIB)};\n    public static final String LIBRARY = "{opt.lib}";\n    public static final String ENGINE_INIT = "{initsym}";\n}}\n'
write(PKG + '.ffi', 'Abi', t)

# math records
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import mathtypes
mathtypes.emit(write, PKG, MATH, BOUNDS, abi)

rep = f'UNIGINE {ver}, {opt.lib}\n' + '\n'.join(f'{k}: {v}' for k, v in counts.items()) + f'\nshapes: {len(shapes)}\nclasses: {len(emitted)}\n\n'
why = collections.Counter(w for _, w in skipped)
rep += 'Skipped by reason:\n' + '\n'.join(f'  {n:4} {w}' for w, n in why.most_common()) + '\n\nRenamed:\n' + '\n'.join('  ' + x for x in renamed)
rep += '\n\nSkipped methods:\n' + '\n'.join(f'  {qual(m)}  [{w}]' for m, w in skipped) + '\n'
if opt.report: open(opt.report, 'w').write(rep)
print(rep[:rep.index('Renamed:')])
