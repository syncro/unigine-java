# unigine-java

Java bindings for the [UNIGINE](https://unigine.com) 2.22 engine, built on the Foreign Function & Memory API (Project
Panama). There is no JNI, no C/C++ shim and nothing to compile natively: Java calls the C++ symbols of `libUnigine`
directly.

This is an unofficial project, not affiliated with or endorsed by UNIGINE. A small game built with it:
[unigine-cube-catcher](https://github.com/syncro/unigine-cube-catcher).

```java
try (Engine engine = Engine.init(Engine.options().dataPath(data))) {
    engine.main(new SystemLogic() {
        @Override public void init() { World.loadWorld("empty_cpp"); }
    }, new WorldLogic() {
        Node box;
        @Override public void init() {
            box = Primitives.createBox(new Vec3f(1, 1, 1));
            box.getEventTransformChanged().connect(n -> System.out.println(n.getWorldPosition()));
        }
        @Override public void update() { box.rotate(0, 0, 90 * Game.getIFps()); }
    });
}
```

## Requirements

- Linux x86-64. JDK 22 or newer at run time; building this repository uses JDK 25, which Gradle downloads if needed
- UNIGINE, **double precision**. The library version is the SDK release it was built for, and they have to match
- For development builds of the engine, the SDK Browser running and signed in

| unigine-java | UNIGINE SDK |
|---|---|
| 2.22.0.2 | 2.22.0.2 |
| 0.1.0 (before this scheme) | 2.22 (2.22.0.0) |

UNIGINE is not included: the bindings need your own copy, and the [UNIGINE license](https://unigine.com/en/company/legal/)
applies to it. `src/generated/java` is derived from the declarations in the UNIGINE SDK headers.

## Installation

### 1. UNIGINE

1. Install the [UNIGINE SDK Browser](https://unigine.com/get-unigine/), sign in and install SDK 2.22.0.2.
2. Create a C++ project: *Templates*, choose a template, *Create Project*, set *Precision* to *Double*. It is only used for its
   engine files and resources, see [Working with a UNIGINE project](#working-with-a-unigine-project). There is no C++ to write
   or compile.
3. Keep the SDK Browser running while you develop. The engine library in a project's `bin/` is a development build, which checks
   the license through the SDK Browser: without it a window shows "Failed to connect to SDK Browser", and a headless run quits by
   itself after a few seconds. Release builds of the engine, in `bin/` of the SDK itself, do not need the SDK Browser.

The project directory, the one with `bin/`, `data/` and `include/`, is called `<project>` below.

### 2. The library

Gradle:

```groovy
repositories {
    maven { url = 'https://syncro.github.io/unigine-java/' }
}

dependencies {
    implementation 'io.github.syncro:unigine-java:2.22.0.2'
}
```

Maven:

```xml
<repository>
    <id>unigine-java</id>
    <url>https://syncro.github.io/unigine-java/</url>
</repository>

<dependency>
    <groupId>io.github.syncro</groupId>
    <artifactId>unigine-java</artifactId>
    <version>2.22.0.2</version>
</dependency>
```

### 3. Running

Pass these options to the JVM (the `UNIGINE_BIN` variable works instead of `unigine.bin`):

```
--enable-native-access=ALL-UNNAMED -Dunigine.bin=<project>/bin
```

and give the engine the data directory: `Engine.options().dataPath(Path.of("<project>/data"))`. For runs without a window use
`Engine.options().headless()`; `-video_offscreen` is not supported by the Community edition.

## Working with a UNIGINE project

Use the project for resources and Java for code:

- **UNIGINE project, SDK Browser and UnigineEditor**: worlds, materials, meshes, textures, lighting and render settings, all
  stored in `<project>/data`.
- **Java project**: all game logic. Load a world with `World.loadWorld("name")` and find its nodes with
  `World.getNodeByName("name")`.

The C++ sources that the project template creates can be ignored. C++ components assigned to nodes in the editor do not run in a
Java application; write that logic in Java. C++ is only needed for what the bindings do not cover, such as engine and editor
plugins (see [How it works](#how-it-works)).

## Building from source

Copy `gradle.properties.example` to `gradle.properties` and set `unigineSdkBrowserProject` to `<project>`, or set `UNIGINE_SDK_BROWSER_PROJECT`.

```bash
./gradlew build                                 # includes 26 tests against the real engine, headless
./gradlew assemble                              # no UNIGINE needed
./gradlew runExample -Pexample=SpinningBoxes    # needs an X display and a Vulkan 1.3 GPU
./gradlew runExample -Pexample=CallOverhead
./gradlew generate                              # after an SDK update; needs g++ and Python with libclang
./gradlew publish -PpagesDir=<checkout of the gh-pages branch>
```

## API

Names match the C++ API, so the UNIGINE C++ documentation applies. What differs:

| C++ | Java |
|---|---|
| `Ptr<Node>` | `Node`; always the exact runtime class, so `instanceof ObjectMeshStatic` works |
| `Unigine::Object` | `SceneObject` |
| `vec3`, `dvec3`/`Vec3`, `ivec3`, `mat4`, `dmat4`/`Mat4` | records `Vec3f`, `Vec3d`, `Vec3i`, `Mat4f`, `Mat4d` in `org.unigine.math` |
| `const char *`, `String` | `String` (UTF-8) |
| `Vector<T> &` | any mutable `java.util.List<T>`, updated in place: `ArrayList`, `java.util.Vector`, ... |
| `T &` (output) | `Ref<T>` |
| `Variable` | `Variable.of(value)` |
| `getEventX().connect(...)` | the same, with a lambda; returns an `EventConnection` |
| default arguments | overloads |
| `unsigned` types | the signed Java type with the same bits |
| other raw pointers | `MemorySegment` |

```java
List<Node> list = new ArrayList<>();
World.getRootNodes(list);

Vector<Node> vector = new Vector<>();       // java.util.Vector works too
World.getRootNodes(vector);
```

These are lists, unrelated to the Java Vector API (`jdk.incubator.vector`), which computes on several numbers with one CPU
instruction (SIMD). The bindings do not use that API: it is still an incubator module in JDK 25, so every application would need
`--add-modules jdk.incubator.vector`. You can use it in your own code for bulk calculations, for example on thousands of
particles or vertices. For 3D math use the records in `org.unigine.math`, such as `Vec3f` and `Mat4d`.

An overload whose Java signature would clash gets a trailing `_`, for example `World.getIntersection_(bounds, objects)`.

**Lifetime.** A wrapper holds one engine reference. It is dropped by `release()`, or by the garbage collector, in which case
the engine sees it at the start of the next frame. As in C++, this frees reference-counted objects (`Image`, `Mesh`) but not
nodes: use `deleteLater()`. Release large images and meshes explicitly; the collector does not see their native size.
Calling a method on a deleted object throws `IllegalStateException`.

**Threads.** Use the engine only from the thread that called `Engine.init`, except in `updateAsyncThread` and
`updateSyncThread`. Start the engine before other busy Java threads: while it initialises, its crash handler temporarily
replaces the JVM's SIGSEGV handler, which HotSpot uses internally.

**Exceptions** thrown by a callback stop the main loop and are rethrown from `Engine.main` or `Engine.iterate`.

**Physics** only runs while there is an active camera: call `Game.setPlayer(...)`.

## How it works

`generator/generate.py` parses the SDK headers with libclang and matches every method with the symbols exported by
`libUnigine`. A small program compiled with g++ measures what the headers do not state: sizes, field offsets, which structs
are returned in registers, vtable slots. From that it writes `src/generated/java` (423 classes, 539 call shapes).

`src/main/java/org/unigine/ffi` is the hand-written runtime: C++ strings, vectors and reference counts; callback and logic
objects whose vtables are built from upcall stubs. It is internal, not API.

Coverage: 15,150 of the 15,407 exported public methods considered (98%). `generator/report.txt` lists the rest with reasons;
mostly instance methods of utility classes outside the `Ptr<>` model. Not covered: header-only C++ (the C++ component
system, math functions; the math records have the common operations), `EditorLogic`, plugins, single precision, Windows.

The bindings are tied to an exact SDK release. Even hotfixes insert enum constants and change signatures, while the engine
keeps reporting 2.22.0.0, so the number of exported symbols is compared when the library is loaded and a mismatch is an error.
For another release run `./gradlew generate -PunigineRelease=<release>`.

## Engine crashes that are not binding bugs

Found by the test sweeps and reproduced with plain C++ programs, on 2.22.0.0:

- `WidgetButton.getImage()` and `getStyleImage()` on a button without an image
- `Json.getVec4()`, `getDVec4()` and `getIVec4()` on a 3-element array

## License

[MIT](LICENSE). It covers this project only, not UNIGINE itself, which has its own [license](https://unigine.com/en/company/legal/).
