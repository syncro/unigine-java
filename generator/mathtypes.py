"""Emits the org.unigine.math value records; component offsets come from the ABI probe."""
def emit(write, PKG, MATH, BOUNDS, abi):
    LAY = {'float': 'JAVA_FLOAT', 'double': 'JAVA_DOUBLE', 'int': 'JAVA_INT'}
    imp = f'import {PKG}.ffi.Codec;\nimport java.lang.foreign.MemorySegment;\nimport java.lang.foreign.SegmentAllocator;\nimport static java.lang.foreign.ValueLayout.*;\n\n'
    def codec(J, q, rd, wr):
        return f'''
    public static final Codec<{J}> CODEC = new Codec<>({abi["size." + q]}, {abi["align." + q]}) {{
        @Override public {J} read(MemorySegment m, long o) {{ return new {J}({rd}); }}
        @Override public void write(MemorySegment m, long o, {J} v, SegmentAllocator a) {{ {wr} }}
    }};
'''
    for k, (J, t, fs) in MATH.items():
        q = 'Unigine::Math::' + k; off = lambda f: abi[f'off.{q}.{f}']
        rd = ', '.join(f'm.get({LAY[t]}, o + {off(f)})' for f in fs)
        wr = ' '.join(f'm.set({LAY[t]}, o + {off(f)}, v.{f});' for f in fs)
        body = codec(J, q, rd, wr) + (vector(J, t, fs) if k[-4:-1] == 'vec' else {'quat': QUAT, 'mat3': MAT3, 'mat4': MAT4F, 'dmat4': MAT4D}[k])
        write(PKG + '.math', J, imp + f'/** {{@code {q}}} */\npublic record {J}({", ".join(t + " " + f for f in fs)}) {{\n{body}}}\n')
    for k, (J, fs) in BOUNDS.items():
        q = 'Unigine::Math::' + k; off = lambda f: abi[f'off.{q}.{f}']
        rd = ', '.join(f'm.get({LAY[t]}, o + {off(f)})' if t in LAY else f'{t}.CODEC.read(m, o + {off(f)})' for t, f in fs)
        wr = ' '.join(f'm.set({LAY[t]}, o + {off(f)}, v.{f});' if t in LAY else f'{t}.CODEC.write(m, o + {off(f)}, v.{f}, a);' for t, f in fs)
        extra = '''
    public boolean isValid() { return minimum.x() <= maximum.x() && minimum.y() <= maximum.y() && minimum.z() <= maximum.z(); }
    public %s center() { return minimum.add(maximum).mul(%s); }
    public %s size() { return maximum.sub(minimum); }
''' % (fs[0][0], '0.5f' if J.endswith('f') else '0.5', fs[0][0]) if 'Box' in J else '\n    public boolean isValid() { return radius >= 0; }\n'
        write(PKG + '.math', J, imp + f'/** {{@code {q}}} */\npublic record {J}({", ".join(t + " " + f for t, f in fs)}) {{\n{codec(J, q, rd, wr)}{extra}}}\n')

def vector(J, t, fs):
    n = len(fs); m = lambda f: ', '.join(f(c) for c in fs)
    s = f'''
    public static final {J} ZERO = new {J}({", ".join("0" for _ in fs)});
    public static final {J} ONE = new {J}({", ".join("1" for _ in fs)});

    public {J} add({J} v) {{ return new {J}({m(lambda c: f"{c} + v.{c}")}); }}
    public {J} sub({J} v) {{ return new {J}({m(lambda c: f"{c} - v.{c}")}); }}
    public {J} mul({J} v) {{ return new {J}({m(lambda c: f"{c} * v.{c}")}); }}
    public {J} mul({t} k) {{ return new {J}({m(lambda c: f"{c} * k")}); }}
    public {J} negate() {{ return new {J}({m(lambda c: f"-{c}")}); }}
    public {t} dot({J} v) {{ return {" + ".join(f"{c} * v.{c}" for c in fs)}; }}
'''
    if t != 'int':
        c = '(float) ' if t == 'float' else ''; o = J[:-1] + ('d' if t == 'float' else 'f')
        s += f'''    public {t} length() {{ return {c}Math.sqrt(dot(this)); }}
    public {t} distance({J} v) {{ return sub(v).length(); }}
    /** Zero-length vectors are returned unchanged. */
    public {J} normalize() {{ {t} l = length(); return l == 0 ? this : mul(1 / l); }}
    public {J} lerp({J} to, {t} k) {{ return add(to.sub(this).mul(k)); }}
    public {o} to{"Double" if t == "float" else "Float"}() {{ return new {o}({m(lambda f: f if t == "float" else "(float) " + f)}); }}
'''
        if n == 3: s += f'    public {J} cross({J} v) {{ return new {J}(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x); }}\n'
    return s

QUAT = '''
    public static final Quat IDENTITY = new Quat(0, 0, 0, 1);

    /** Rotation about an axis by an angle in degrees, like the C++ {@code quat(axis, angle)}. */
    public static Quat rotation(Vec3f axis, float degrees) {
        Vec3f n = axis.normalize();
        double h = Math.toRadians(degrees) / 2;
        float s = (float) Math.sin(h);
        return new Quat(n.x() * s, n.y() * s, n.z() * s, (float) Math.cos(h));
    }

    /** Applies {@code q} first, then this rotation. */
    public Quat mul(Quat q) {
        return new Quat(w * q.x + x * q.w + y * q.z - z * q.y, w * q.y + y * q.w + z * q.x - x * q.z,
                w * q.z + z * q.w + x * q.y - y * q.x, w * q.w - x * q.x - y * q.y - z * q.z);
    }

    public Quat conjugate() { return new Quat(-x, -y, -z, w); }

    public Quat normalize() {
        float l = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        return l == 0 ? IDENTITY : new Quat(x / l, y / l, z / l, w / l);
    }

    public Vec3f rotate(Vec3f v) {
        Vec3f u = new Vec3f(x, y, z), t = u.cross(v).mul(2);
        return v.add(t.mul(w)).add(u.cross(t));
    }
'''
MAT3 = '''
    public static final Mat3f IDENTITY = new Mat3f(1, 0, 0, 0, 1, 0, 0, 0, 1);

    public Vec3f mul(Vec3f v) {
        return new Vec3f(m00 * v.x() + m01 * v.y() + m02 * v.z(), m10 * v.x() + m11 * v.y() + m12 * v.z(),
                m20 * v.x() + m21 * v.y() + m22 * v.z());
    }
'''
def _mat(J, t, V, four):
    rows = 4 if four else 3
    cast = '(float) ' if t == 'float' else ''
    ident = ', '.join('1' if r == c else '0' for c in range(4) for r in range(rows))
    cells = lambda f: ',\n                '.join(', '.join(f(r, c) for r in range(rows)) for c in range(4))
    def mul(r, c):
        e = ' + '.join(f'm{r}{k} * b.m{k}{c}' for k in range(rows))
        return e + (f' + m{r}3' if not four and c == 3 else '')
    rot = {(0, 0): '1 - 2 * (y * y + z * z)', (0, 1): '2 * (x * y - w * z)', (0, 2): '2 * (x * z + w * y)', (1, 0): '2 * (x * y + w * z)',
           (1, 1): '1 - 2 * (x * x + z * z)', (1, 2): '2 * (y * z - w * x)', (2, 0): '2 * (x * z - w * y)', (2, 1): '2 * (y * z + w * x)', (2, 2): '1 - 2 * (x * x + y * y)'}
    tr = lambda r, c: 't.%s()' % 'xyz'[r] if c == 3 and r < 3 else ('1' if r == c else '0')
    comp = lambda r, c: tr(r, c) if c == 3 or r == 3 else rot[(r, c)]
    sc = lambda r, c: ('v.%s()' % 'xyz'[r] if r < 3 else '1') if r == c else '0'
    return f'''
    public static final {J} IDENTITY = new {J}({ident});

    public static {J} translation({V} t) {{
        return new {J}({cells(tr)});
    }}

    public static {J} scaling({V} v) {{
        return new {J}({cells(sc)});
    }}

    /** Rotation followed by translation. */
    public static {J} compose(Quat q, {V} t) {{
        {t} x = q.x(), y = q.y(), z = q.z(), w = q.w();
        return new {J}({cells(comp)});
    }}

    /** Matrix product: the result applies {{@code b}} first, then this. */
    public {J} mul({J} b) {{
        return new {J}({cells(mul)});
    }}

    /** Transforms a point. */
    public {V} mul({V} p) {{
        return new {V}({", ".join(f"m{r}0 * p.x() + m{r}1 * p.y() + m{r}2 * p.z() + m{r}3" for r in range(3))});
    }}

    public {V} translation() {{ return new {V}(m03, m13, m23); }}
'''
MAT4F, MAT4D = _mat('Mat4f', 'float', 'Vec3f', True), _mat('Mat4d', 'double', 'Vec3d', False)
