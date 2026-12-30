package org.unigine.examples;

import org.unigine.*;
import org.unigine.math.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A ring of coloured boxes, a falling stack and a camera, all created from Java.
 * With -Dscreenshot=name.png it saves one frame to bin/screenshots of the UNIGINE project and quits; Esc quits otherwise.
 */
public final class SpinningBoxes {
    public static void main(String[] args) {
        Engine.Options options = Engine.options()
                .dataPath(Path.of(System.getProperty("unigine.data")))
                .windowTitle("unigine-java")
                .arg("-main_window_size", 1280, 720)
                .arg("-sound_app", "null")
                .arg("-microprofile_enabled", 0)
                .console("config_autosave 0");
        for (String a : args) options.arg(a);

        try (Engine engine = Engine.init(options)) {
            engine.main(new SystemLogic() {
                @Override public void init() { World.loadWorld("empty_cpp"); }
            }, new Scene(System.getProperty("screenshot")));
        }
    }

    static final class Scene extends WorldLogic {
        private final List<Node> ring = new ArrayList<>();
        private final String screenshot;
        private int frame;

        Scene(String screenshot) { this.screenshot = screenshot; }

        @Override public void init() {
            for (int i = 0; i < 12; i++) {
                double a = Math.TAU * i / 12;
                SceneObject box = box(new Vec3f(0.7f, 0.7f, 0.7f), new Vec4f(i / 12f, 0.35f, 1 - i / 12f, 1));
                box.setWorldPosition(new Vec3d(4 * Math.cos(a), 4 * Math.sin(a), 1.5));
                ring.add(box);
            }
            for (int i = 0; i < 5; i++) {
                SceneObject box = box(Vec3f.ONE, new Vec4f(1, 0.6f, 0.1f, 1));
                box.setWorldTransform(Mat4d.compose(Quat.rotation(new Vec3f(1, 1, 0), 15 * i), new Vec3d(0, 0, 2 + 1.5 * i)));
                ShapeBox.create(BodyRigid.create(box), Vec3f.ONE);
            }
            PlayerSpectator camera = PlayerSpectator.create();
            camera.setWorldPosition(new Vec3d(0, -11, 6));
            camera.worldLookAt(new Vec3d(0, 0, 1.5));
            Game.setPlayer(camera);
        }

        private static SceneObject box(Vec3f size, Vec4f color) {
            ObjectMeshDynamic box = Primitives.createBox(size);
            Material material = Materials.findManualMaterial("Unigine::mesh_base").inherit();
            material.setParameterFloat4("albedo_color", color);
            box.setMaterial(material, "*");
            return box;
        }

        @Override public void update() {
            for (Node box : ring) box.rotate(0, 0, 90 * Game.getIFps());
            frame++;
            if (screenshot != null && frame == 60) Console.run("screenshot " + screenshot);
            if (screenshot != null && frame == 70 || Input.isKeyDown(Input.KEY.KEY_ESC)) Engine.get().quit();
        }
    }
}
