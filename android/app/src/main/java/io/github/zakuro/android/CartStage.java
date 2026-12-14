package io.github.zakuro.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.opengles.GL10;

/**
 * The game picker's grid of cartridges (its lower view): every installed game as a 3D 3DS cartridge standing in its
 * tile, each wearing a label made from its own icon and banner (CartArt) and its code on the back. The grid
 * (GameGrid) owns the tiles, the cursor and the input; it tells the stage where the tiles are ({@link #layout}), how
 * far the pages have slid ({@link #scrollTo}) and which game is chosen ({@link #choose}), and the stage draws a cart
 * in each tile.
 *
 * <p>The carts react to the grid as light physical things: each follows its tile on a spring, so when the pages slide
 * the carts lag a little behind, lean into the motion and settle with a small sway, the columns a beat apart. The
 * chosen cart pops forward. The plastic catches light in flat bands, with a dark line where a face
 * turns away (a rim, not an outline pass: the model's faces are double-sided), and a thin prism glint across the cart
 * that shifts as it leans and as it moves across the screen, like light refracted through its plastic. When a game is
 * chosen to play ({@link #seat}) its cart spins once in its place and slides down into a slot that opens in its tile,
 * with a soft click as it goes in.
 *
 * <p>The cart is one small mesh (about two hundred triangles, made by android/exalt/cart3ds.py from "3DS Cartridge"
 * by SGLilac, CC BY 4.0: assets/licenses/3DS-CARTRIDGE-MODEL.txt) with the model's colour texture, whose sample label
 * and back stamp are painted out; the shader puts each game's label on the sticker and its code on the back. Drawn
 * with OpenGL ES 3 in a see-through surface over the grid's tiles (the tiles' glass, names and the cursor show around
 * the carts; nothing may be drawn over them), only while something moves: a settled grid costs nothing per frame. An
 * app built without the asset has no stage ({@link #create} returns null) and the grid shows flat tiles. The click is
 * made here from a few decaying tones and a burst of noise: no sound file.
 */
final class CartStage extends GLSurfaceView implements GLSurfaceView.Renderer {
    private static final String TAG = "EmblemDS";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String MESH_ASSET = "cart/cart3ds.mesh", BODY_ASSET = "cart/body.png";
    private static final int MESH_MAGIC = 0x33545243; // "CRT3"
    private static final int MESH_HEADER_BYTES = 12 + 8 * 4; // magic, counts, the label and back rectangles
    private static final int VERTEX_FLOATS = 8; // position, normal, texture uv
    private static final int[] ATTRIBUTE_SIZES = {3, 3, 2};
    private static final int MAX_MESH_BYTES = 1 << 20;

    // The camera: a narrow view from far enough that the tiles' pixels map onto the carts' plane almost flatly
    private static final float FOV_DEGREES = 22f;
    private static final float CAMERA_DISTANCE = 6f;
    private static final float HALF_HEIGHT = CAMERA_DISTANCE * (float) Math.tan(Math.toRadians(FOV_DEGREES / 2));

    /** A cart fills at most this share of its tile's height (above the name, when the tile shows one) and width. */
    private static final float CART_FILL_HEIGHT = 0.84f, CART_FILL_WIDTH = 0.80f;
    private static final float MINI_SCALE = 0.72f, MINI_POP = 0.45f, MINI_STAGGER = 0.35f;
    private static final float HOVER_OFFSET = 0.17f, HOVER_SCALE = 0.6f;

    // The springs (per second): how a cart follows its tile, and how the chosen one pops forward. Each column follows
    // a little more loosely than the one before, so a sliding page comes in as a ripple.
    private static final float FOLLOW_STIFFNESS = 150f, FOLLOW_DAMPING_RATIO = 0.5f, COLUMN_LOOSENESS = 0.14f;
    private static final float POP_STIFFNESS = 260f, POP_DAMPING_RATIO = 0.42f;
    /** A cart leans this many degrees per tile width a second it moves, at most MAX_LEAN_DEGREES. */
    private static final float LEAN_PER_SPEED = 9f, MAX_LEAN_DEGREES = 32f;
    /** At rest a cart stands turned a little to the left, its top tipped toward the eye: it reads as a solid thing, not a card. */
    private static final float REST_TURN_DEGREES = -18f, REST_TIP_DEGREES = 8f;
    /** The chosen cart: this much nearer (in cart heights) and bigger, leaning back this much. */
    private static final float POP_NEARER = 0.35f, POP_BIGGER = 0.07f, POP_LEAN_BACK_DEGREES = 9f;
    /** Below this (in tile widths), a spring has settled; when all have, the stage stops drawing. */
    private static final float SETTLED = 0.0006f;
    private static final float MAX_STEP_SECONDS = 1f / 30f;
    private static final int DROP_GAP_MS = 45, SWEEP_MS = 500;

    // Seating: the cart spins once in its place, rising a little, then slides down into the slot that opened in its
    // tile (seconds from the start). The click is when it is in; the stage says so (seat's callback) a moment later.
    private static final float SEAT_SPIN = 0.42f, SEAT_RISE = 0.08f;
    private static final float SEAT_DROP = 0.22f;
    private static final float SEAT_CLICK_AT = SEAT_SPIN + SEAT_DROP;
    private static final float SEAT_DONE = SEAT_CLICK_AT + 0.08f, SLOT_CLOSE = 0.12f;
    /** The slot: at the cart's foot (this share of its height above its bottom), a little wider than the cart. */
    private static final float SLOT_FROM_BOTTOM = 0.04f, SLOT_WIDTH = 1.12f, SLOT_THICKNESS = 0.035f;
    /** The other carts while one is seated: dimmed to this. */
    private static final float SEATED_OTHERS = 0.45f;

    private static final String VERTEX_SHADER =
        "uniform mat4 uProjection;\n"
        + "uniform mat4 uModel;\n"
        + "attribute vec3 aPosition;\n"
        + "attribute vec3 aNormal;\n"
        + "attribute vec2 aUv;\n"
        + "varying vec3 vNormal;\n"
        + "varying vec2 vUv;\n"
        + "varying vec3 vView;\n"
        + "varying vec3 vLocal;\n"
        + "void main() {\n"
        + "  vec4 world = uModel * vec4(aPosition, 1.0);\n"
        + "  vNormal = mat3(uModel) * aNormal;\n"
        + "  vUv = aUv;\n"
        + "  vView = -world.xyz;\n"
        + "  vLocal = aPosition;\n"
        + "  gl_Position = uProjection * world;\n"
        + "}\n";

    // The model's faces are double-sided: light the side that faces the camera. The label goes
    // where the body's texture has its (blank) sticker, which is lighter than the plastic, so the sticker's cut
    // corner stays plastic. uGlint moves the prism glint along the cart (with its lean and its place on screen),
    // uShine sets how bright the glint is.
    private static final String FRAGMENT_SHADER =
        "precision mediump float;\n"
        + "uniform sampler2D uBody;\n"
        + "uniform sampler2D uLabel;\n"
        + "uniform sampler2D uBack;\n"
        + "uniform vec4 uLabelRect;\n"
        + "uniform vec4 uBackRect;\n"
        + "const int BANDS = 3;\n"
        + "const float EDGE_STRENGTH = 0.84;\n"
        + "const float GLINT_LEVEL = 0.16;\n"
        + "uniform float uBrightness;\n"
        + "uniform float uOpacity;\n"
        + "uniform float uGlint;\n"
        + "uniform float uSweep;\n"
        + "uniform float uShine;\n"
        + "varying vec3 vNormal;\n"
        + "varying vec2 vUv;\n"
        + "varying vec3 vView;\n"
        + "varying vec3 vLocal;\n"
        + "void main() {\n"
        + "  vec3 normal = normalize(vNormal);\n"
        + "  vec3 view = normalize(vView);\n"
        + "  if (dot(normal, view) < 0.0) normal = -normal;\n"
        + "  vec3 light = normalize(vec3(-0.45, 0.60, 0.66));\n"
        + "  vec3 base = texture2D(uBody, vUv).rgb;\n"
        + "  float diffuse = max(dot(normal, light), 0.0);\n"
        + "  float level = 0.0;\n"
        + "  for (int i = 1; i < BANDS; ++i) {\n"
        + "    float edge = (float(i) - 0.5) / float(BANDS - 1);\n"
        + "    level += smoothstep(edge - 0.04, edge + 0.04, diffuse);\n"
        + "  }\n"
        + "  float shade = 0.66 + 0.34 * level / float(BANDS - 1);\n"
        + "  float facing = max(dot(normal, view), 0.0);\n"
        + "  float ink = 1.0 - smoothstep(0.25, 0.30, facing);\n"
        + "  float d = fract((vLocal.x * 0.9 + vLocal.y * 0.55) * 1.2 + uGlint) - 0.5;\n"
        + "  vec3 prism = 1.0 - smoothstep(vec3(0.006), vec3(0.025), abs(vec3(d) + vec3(-0.012, 0.0, 0.012)));\n"
        + "  float band = abs(vLocal.x - 0.38 * vLocal.y + 0.69 - uSweep);\n"
        + "  vec3 lit = base * shade + prism * (GLINT_LEVEL * uShine * facing);\n"
        + "  lit += (1.0 - smoothstep(0.0, 0.075, band)) * vec3(0.11, 0.13, 0.16);\n"
        + "  lit *= 1.0 - EDGE_STRENGTH * ink;\n"
        // Composite the printed art last so the plastic's lighting never washes it out.
        + "  vec2 l = (vUv - uLabelRect.xy) / (uLabelRect.zw - uLabelRect.xy);\n"
        + "  if (l.x >= 0.0 && l.y >= 0.0 && l.x <= 1.0 && l.y <= 1.0) {\n"
        + "    float sticker = smoothstep(0.82, 0.88, base.g);\n"
        + "    lit = mix(lit, texture2D(uLabel, l).rgb, sticker);\n"
        + "  }\n"
        + "  vec2 b = (vUv - uBackRect.xy) / (uBackRect.zw - uBackRect.xy);\n"
        + "  if (b.x >= 0.0 && b.y >= 0.0 && b.x <= 1.0 && b.y <= 1.0) {\n"
        // The back's code over the plastic (the texture's colours come multiplied by their alpha)
        + "    vec4 text = texture2D(uBack, b);\n"
        + "    lit = lit * (1.0 - text.a) + text.rgb;\n"
        + "  }\n"
        + "  gl_FragColor = vec4(lit * uBrightness * uOpacity, uOpacity);\n"
        + "}\n";

    private static final String FLAT_FRAGMENT_SHADER =
        "precision mediump float;\n"
        + "uniform vec4 uColor;\n"
        + "void main() { gl_FragColor = uColor; }\n";
    // All of the shadow at one depth, at the back: a pixel it covers once is not drawn again (the depth test), so
    // overlapping faces, copies and carts never darken it twice
    private static final String SHADOW_VERTEX_SHADER =
        "uniform mat4 uProjection;\n"
        + "uniform mat4 uModel;\n"
        + "attribute vec3 aPosition;\n"
        + "void main() {\n"
        + "  gl_Position = uProjection * (uModel * vec4(aPosition, 1.0));\n"
        + "  gl_Position.z = 0.9999 * gl_Position.w;\n"
        + "}\n";

    // The shadow: the cart's outline on the tile behind it, down and to the right of the cart (the light is at the
    // upper left), a ring of lighter copies round a dark one for a soft edge. In cart heights.
    private static final float SHADOW_RIGHT = 0.09f;
    private static final float SHADOW_DOWN = 0.07f;
    private static final float SHADOW_BEHIND = 0.6f;
    private static final float SHADOW_BLUR = 0.025f;
    private static final int SHADOW_RING = 8;
    private static final float SHADOW_CORE = 0.62f; // of the tile's brightness
    private static final float SHADOW_EDGE = 0.86f;

    /** A cart for the grid: what the picker shows for one tile. */
    static final class Card {
        /** Tells a cart from the others across changes of the grid (its game), so it keeps its place and motion. */
        final String key;
        final Bitmap label;
        final Bitmap back;

        Card(String key, Bitmap label, Bitmap back) {
            this.key = key;
            this.label = label;
            this.back = back;
        }
    }

    /** Where the grid's tiles are, in the stage's pixels (the stage covers the grid's page exactly). */
    static final class Layout {
        final int width, height, size;
        final float cellWidth, cellHeight, gap, nameHeight;

        /** nameHeight: the room at the bottom of a tile that its name takes (0: no names). */
        Layout(int width, int height, int size, float cellWidth, float cellHeight, float gap, float nameHeight) {
            this.width = width; this.height = height; this.size = size;
            this.cellWidth = cellWidth; this.cellHeight = cellHeight; this.gap = gap; this.nameHeight = nameHeight;
        }
    }

    /** A cart in the grid. Made on the main thread; its motion and textures are the GL thread's. */
    private static final class Slot {
        final Card card;

        // GL thread only
        int labelTexture;
        int backTexture;
        int textureGeneration = -1;
        boolean placed, dropping, waiting;
        /** Where the cart is across and up (the scene's units) and how fast it goes, on its spring to its tile. */
        float x, y, vx, vy;
        /** How far it has popped forward (0..1, overshooting a little) and how fast. */
        float pop, popSpeed;
        float lean, height, opacity = 1f;
        float fromX, fromY, fromHeight, fromPop;

        Slot(Card card) {
            this.card = card;
        }
    }

    /** A slot keeps its springs and textures when its place changes, including into and out of a folder. */
    private static final class Place {
        final Slot slot;
        final int tile, member, count; // count zero for a full-size cart

        Place(Slot slot, int tile, int member, int count) {
            this.slot = slot; this.tile = tile; this.member = member; this.count = count;
        }
    }

    private static final class Grid {
        final Place[] places;
        final int chosen, hovering;
        // During a zoom the departing carts follow the destination's carts in the array.
        final Grid destination;
        final int pivot;
        final boolean opening;
        volatile float progress;
        volatile boolean snap;
        boolean first = true; // GL thread only

        Grid(Place[] places, int chosen, int hovering) {
            this.places = places; this.chosen = chosen; this.hovering = hovering;
            destination = null; pivot = -1; opening = false;
        }

        Grid(Grid destination, Place[] places, int pivot, boolean opening) {
            this.destination = destination; this.places = places; this.pivot = pivot; this.opening = opening;
            chosen = destination.chosen; hovering = -1;
        }
    }

    private final FloatBuffer vertices;
    private final ShortBuffer indices;
    private final int indexCount;
    private final Bitmap body;
    /** The sticker's and the back code's rectangles in the body's texture: u0 v0 u1 v1. */
    private final float[] labelRect = new float[4];
    private final float[] backRect = new float[4];
    /** The model's centre, and its width over its height. */
    private final float centreX, centreY, modelAspect;

    // Shared with the GL thread
    private volatile Grid grid = new Grid(new Place[0], 0, -1);
    private volatile Layout layout;
    /** How far the pages have slid: 1 is one page to the left. */
    private volatile float scroll;
    private volatile boolean ready;
    private volatile long lastChoiceMs;
    private volatile long sweepStartMs;
    private volatile float bumpX, bumpY;
    /** A seating was asked for (seat): it starts with the next frame drawn. */
    private volatile boolean seatWanted;
    private volatile Runnable whenSeated;
    /** A seating is to be undone (unseat): the cart is back in its place with the next frame. */
    private volatile boolean unseatWanted;
    private volatile boolean paused, released;

    // GL thread only
    private boolean entered;
    private long dropStartMs;
    private int sweepLocation, opacityLocation;
    private int program;
    private int projectionLocation, modelLocation, brightnessLocation, glintLocation, shineLocation;
    private int labelRectLocation, backRectLocation;
    private final int[] attributes = new int[ATTRIBUTE_SIZES.length];
    private int shadowProgram;
    private int shadowProjection, shadowPose, shadowColor, shadowPosition;
    private final int[] textureNames = new int[2];
    /** Counts GL contexts: a texture made in an earlier one is gone. */
    private int generation;
    private int bodyTexture;
    private float aspect = 1f;
    private final float[] projection = new float[16];
    private final float[] model = new float[16];
    private final float[] shadowModel = new float[16];
    private final float[] scratch = new float[16];
    private final FloatBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private long lastFrameMs;
    /** When the chosen cart's seating started (0: it is not being seated). */
    private long seatStartMs;
    private boolean clickDue;

    /** A stage, or null when the app has no cart model (or it can't be read). */
    static CartStage create(Context context) {
        ByteBuffer mesh;
        try (InputStream in = context.getAssets().open(MESH_ASSET)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int read;
            while ((read = in.read(chunk)) > 0) {
                bytes.write(chunk, 0, read);
                if (bytes.size() > MAX_MESH_BYTES) {
                    throw new IOException("too large");
                }
            }
            mesh = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        } catch (IOException e) {
            Log.i(TAG, "No cart model (" + e + "): the grid shows flat tiles");
            return null;
        }
        if (mesh.capacity() < MESH_HEADER_BYTES || mesh.getInt(0) != MESH_MAGIC) {
            Log.w(TAG, "The cart model is not a mesh this build reads");
            return null;
        }
        float[] rects = new float[8];
        for (int i = 0; i < 8; i++) {
            rects[i] = mesh.getFloat(12 + i * 4);
        }
        int vertexCount = mesh.getInt(4);
        int indexCount = mesh.getInt(8);
        long size = MESH_HEADER_BYTES + (long) vertexCount * VERTEX_FLOATS * 4 + (long) indexCount * 2;
        if (vertexCount < 3 || vertexCount > 65535 || indexCount < 3 || indexCount % 3 != 0 || size > mesh.capacity()) {
            Log.w(TAG, "The cart model's sizes don't fit its file");
            return null;
        }
        FloatBuffer vertices = ByteBuffer.allocateDirect(vertexCount * VERTEX_FLOATS * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer();
        mesh.position(MESH_HEADER_BYTES);
        for (int i = 0; i < vertexCount * VERTEX_FLOATS; i++) {
            vertices.put(mesh.getFloat());
        }
        ShortBuffer indices = ByteBuffer.allocateDirect(indexCount * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int i = 0; i < indexCount; i++) {
            int index = mesh.getShort() & 0xFFFF;
            if (index >= vertexCount) {
                Log.w(TAG, "The cart model points past its vertices");
                return null;
            }
            indices.put((short) index);
        }
        Bitmap body;
        try (InputStream in = context.getAssets().open(BODY_ASSET)) {
            body = android.graphics.BitmapFactory.decodeStream(in);
        } catch (IOException e) {
            Log.w(TAG, "No cart texture: the grid shows flat tiles", e);
            return null;
        }
        if (body == null) {
            Log.w(TAG, "No cart texture: the grid shows flat tiles");
            return null;
        }
        return new CartStage(context, vertices, indices, indexCount, body, rects);
    }

    private CartStage(Context context, FloatBuffer vertices, ShortBuffer indices, int indexCount, Bitmap body, float[] rects) {
        super(context);
        this.body = body;
        System.arraycopy(rects, 0, labelRect, 0, 4);
        System.arraycopy(rects, 4, backRect, 0, 4);
        this.vertices = vertices;
        this.indices = indices;
        this.indexCount = indexCount;
        // The model's bounds: its centre goes in the middle of its tile, its shape decides how big it can be there
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int v = 0; v < vertices.capacity() / VERTEX_FLOATS; v++) {
            float x = vertices.get(v * VERTEX_FLOATS), y = vertices.get(v * VERTEX_FLOATS + 1);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        centreX = (minX + maxX) / 2f;
        centreY = (minY + maxY) / 2f;
        modelAspect = (maxX - minX) / Math.max(1e-3f, maxY - minY);
        setEGLContextClientVersion(3); // the app needs OpenGL ES 3.2 anyway (the manifest)
        setEGLConfigChooser(CartStage::chooseConfig);
        // see-through, over the window: the tiles show where nothing is drawn (no view may be drawn over the stage)
        getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        setZOrderOnTop(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    /** Smooth edges (4 samples) where the device has them, else a plain 8-bit config; with alpha and a depth buffer. */
    private static EGLConfig chooseConfig(EGL10 egl, EGLDisplay display) {
        final int EGL_OPENGL_ES3_BIT = 0x40;
        for (int samples : new int[] {4, 0}) {
            int[] attributes = {
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL10.EGL_SAMPLE_BUFFERS, samples > 0 ? 1 : 0, EGL10.EGL_SAMPLES, samples,
                EGL10.EGL_NONE,
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            if (egl.eglChooseConfig(display, attributes, configs, 1, count) && count[0] > 0) {
                return configs[0];
            }
        }
        throw new IllegalArgumentException("No OpenGL ES 3 config");
    }

    /** The sticker's width over its height in the cart's texture (and on the cart): what a label is drawn for. */
    float labelAspect() {
        return (labelRect[2] - labelRect[0]) / (labelRect[3] - labelRect[1]);
    }

    /**
     * The grid's carts, in its order, and which is chosen. A game that was already there keeps its cart and its
     * motion; a new one stands in its tile.
     */
    void setCarts(List<GameGrid.Item> items, int chosen, int hovering, int pivot, boolean opening) {
        if (released) return;
        IdentityHashMap<Card, Slot> old = new IdentityHashMap<>();
        for (Place place : grid.places) old.put(place.slot.card, place.slot);
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            GameGrid.Item tile = items.get(i);
            int count = tile.members == null ? 0 : tile.members.size();
            for (int j = 0; j < Math.max(1, count); j++) {
                Card card = count == 0 ? tile.card : tile.members.get(j).card;
                Slot kept = old.remove(card);
                places.add(new Place(kept != null ? kept : new Slot(card), i, j, count));
            }
        }
        Grid next = new Grid(places.toArray(new Place[0]), chosen, hovering);
        // A rebuild can reach us before the GL thread has drawn the end of the zoom.
        next.snap = pivot >= 0 || grid.snap;
        if (pivot >= 0) {
            for (Place place : grid.places) if (old.containsKey(place.slot.card)) places.add(place);
            grid = new Grid(next, places.toArray(new Place[0]), pivot, opening);
        } else {
            grid = next;
            for (Slot slot : old.values()) retire(slot);
        }
        requestFrame();
    }

    void zoom(float progress) {
        grid.progress = progress;
        requestFrame();
    }

    void finishZoom() {
        Grid current = grid;
        if (current.destination == null) return;
        grid = current.destination;
        for (int i = grid.places.length; i < current.places.length; i++) retire(current.places[i].slot);
        requestFrame();
    }

    private void retire(Slot slot) {
        // Only the GL context which made these textures can delete them.
        queueEvent(() -> {
            if (!paused && slot.textureGeneration == generation) {
                textureNames[0] = slot.labelTexture;
                textureNames[1] = slot.backTexture;
                GLES20.glDeleteTextures(2, textureNames, 0);
            }
            slot.textureGeneration = -1;
        });
    }

    /** Where the tiles are now (the grid was laid out again, or its size changed). */
    void layout(Layout next) {
        layout = next;
        requestFrame();
    }

    /** The pages have slid to here (1: one page to the left); the carts follow on their springs. */
    void scrollTo(float pages) {
        if (pages == scroll) return;
        scroll = pages;
        requestFrame();
    }

    void enter() {
        if (ready) return;
        ready = true;
        requestFrame();
    }

    void bump(float x, float y) {
        bumpX = x; bumpY = y;
        requestFrame();
    }

    /** Another cart is chosen: it pops forward, the last one settles back. */
    void choose(int index) {
        Grid current = grid;
        if (index >= 0 && index < current.places.length && index != current.chosen) {
            long now = SystemClock.uptimeMillis();
            float scale = Glass.motionScale();
            sweepStartMs = scale > 0f && now - lastChoiceMs >= SWEEP_MS * scale ? now : 0;
            lastChoiceMs = now;
            Grid next = new Grid(current.places, index, -1);
            // A choice made before the frame after a zoom must not turn its landing into a spring from elsewhere.
            next.snap = current.snap;
            grid = next;
            requestFrame();
        }
    }

    /**
     * The chosen game is to be played: its cart spins once in its place and slides down into its slot, with a soft
     * click as it goes in. whenSeated runs on the main thread once it is in (about two thirds of a second later),
     * only if the stage is drawing; a caller that must go on regardless keeps a timer of its own.
     */
    void seat(Runnable whenSeated) {
        if (released) return;
        this.whenSeated = whenSeated;
        seatWanted = true;
        requestFrame();
    }

    /** The game did not start after all: the cart is back in its place. */
    void unseat() {
        whenSeated = null;
        seatWanted = false;
        unseatWanted = true;
        requestFrame();
    }

    private void requestFrame() {
        if (!paused && !released) requestRender();
    }

    void pause() {
        if (paused) return;
        paused = true;
        sweepStartMs = 0;
        onPause();
        dropStartMs = 0;
        lastFrameMs = 0;
    }

    boolean isPaused() { return paused; }

    void resume() {
        if (released || !paused) return;
        paused = false;
        onResume();
        requestFrame();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (paused) onPause(); // GLSurfaceView can start a new thread on reattach
    }

    /**
     * A game is starting: the stage stops drawing, its GL context (with every texture) goes, and it lets go of the
     * carts' labels, so nothing of the picker is held while the game runs.
     */
    void release() {
        if (released) return;
        released = true;
        grid = new Grid(new Place[0], 0, -1);
        whenSeated = null;
        pause();
        body.recycle();
    }

    // --- drawing (GL thread) ----------------------------------------------------------------------

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        if (released) return;
        // A new context: the textures and program locations of the last one are gone with it
        generation++;
        program = link(VERTEX_SHADER, FRAGMENT_SHADER);
        shadowProgram = link(SHADOW_VERTEX_SHADER, FLAT_FRAGMENT_SHADER);
        if (program == 0 || shadowProgram == 0) return;

        projectionLocation = GLES20.glGetUniformLocation(program, "uProjection");
        modelLocation = GLES20.glGetUniformLocation(program, "uModel");
        brightnessLocation = GLES20.glGetUniformLocation(program, "uBrightness");
        glintLocation = GLES20.glGetUniformLocation(program, "uGlint");
        opacityLocation = GLES20.glGetUniformLocation(program, "uOpacity");
        sweepLocation = GLES20.glGetUniformLocation(program, "uSweep");
        shineLocation = GLES20.glGetUniformLocation(program, "uShine");
        labelRectLocation = GLES20.glGetUniformLocation(program, "uLabelRect");
        backRectLocation = GLES20.glGetUniformLocation(program, "uBackRect");
        attributes[0] = GLES20.glGetAttribLocation(program, "aPosition");
        attributes[1] = GLES20.glGetAttribLocation(program, "aNormal");
        attributes[2] = GLES20.glGetAttribLocation(program, "aUv");
        GLES20.glUseProgram(program);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uBody"), 0);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uLabel"), 1);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uBack"), 2);

        shadowProjection = GLES20.glGetUniformLocation(shadowProgram, "uProjection");
        shadowPose = GLES20.glGetUniformLocation(shadowProgram, "uModel");
        shadowColor = GLES20.glGetUniformLocation(shadowProgram, "uColor");
        shadowPosition = GLES20.glGetAttribLocation(shadowProgram, "aPosition");

        bodyTexture = texture(body);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        aspect = height > 0 ? (float) width / height : 1f;
        Matrix.perspectiveM(projection, 0, FOV_DEGREES, aspect, 1f, 30f);
    }

    private int texture(Bitmap picture) {
        GLES20.glGenTextures(1, textureNames, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureNames[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0);
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        return textureNames[0];
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        if (paused || released) return;
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        Grid current = grid;
        Layout at = layout;
        if (!ready || program == 0 || shadowProgram == 0 || current.places.length == 0 || at == null || at.height == 0) {
            lastFrameMs = 0;
            return;
        }
        long now = SystemClock.uptimeMillis();
        float scale = Glass.motionScale();
        float step = lastFrameMs == 0 || scale == 0f ? 0f : Math.min(MAX_STEP_SECONDS, (now - lastFrameMs) / (1000f * scale));
        lastFrameMs = now;
        if (unseatWanted) {
            unseatWanted = false;
            seatStartMs = 0;
            clickDue = false;
        }
        if (seatWanted) {
            seatWanted = false;
            seatStartMs = now;
            clickDue = true;
        }
        // Seconds into the seating, or negative when there is none
        float seat = seatStartMs == 0 ? -1f : scale == 0f ? SEAT_CLICK_AT + SLOT_CLOSE : (now - seatStartMs) / (1000f * Math.min(1f, scale));
        if (clickDue && seat >= SEAT_CLICK_AT) {
            clickDue = false;
            MAIN.post(CartStage::playClick);
        }
        Runnable seated = whenSeated;
        if (seated != null && seat >= SEAT_DONE) {
            whenSeated = null;
            MAIN.post(seated);
        }

        // The scene's units per pixel: the tiles' pixels map onto the plane the carts stand in
        float unit = 2f * HALF_HEIGHT / at.height;
        float cartRoom = Math.max(0f, at.cellHeight - at.nameHeight);
        float cartHeight = Math.max(0f, Math.min(cartRoom * CART_FILL_HEIGHT, at.cellWidth * CART_FILL_WIDTH / modelAspect)) * unit;
        boolean moving = seat >= 0f && seat < SEAT_CLICK_AT + SLOT_CLOSE;
        float scrolled = scroll;
        int perPage = at.size * at.size;
        boolean dropping = !entered && scale > 0f && seat < 0f && cartHeight > 0f;
        if (cartHeight > 0f) entered = true;
        if (dropping) dropStartMs = now;
        if (scale == 0f || seat >= 0f || scrolled != current.chosen / perPage || lastChoiceMs != 0
                || now - dropStartMs >= (perPage - 1) * DROP_GAP_MS * scale) dropStartMs = 0;
        long sweepStart = sweepStartMs;
        float sweep = sweepStart == 0 || scale == 0f || seat >= 0f ? 1f : Math.min(1f, (now - sweepStart) / (SWEEP_MS * scale));
        moving |= sweep < 1f;
        float dx = bumpX * unit, dy = -bumpY * unit;
        boolean zooming = current.destination != null;
        float t = current.progress;
        float pivotX = (current.pivot % at.size * (at.cellWidth + at.gap) + (at.cellWidth - at.width) / 2f) * unit;
        float pivotY = ((at.height - cartRoom) / 2f - current.pivot / at.size * (at.cellHeight + at.gap)) * unit;
        boolean overFolder = false;
        if (current.hovering >= 0) {
            for (Place place : current.places) if (place.tile == current.chosen) { overFolder = place.count > 0; break; }
        }
        for (int i = 0; i < current.places.length; i++) {
            Place place = current.places[i];
            Slot slot = place.slot;
            boolean hover = place.tile == current.hovering;
            int position = hover ? current.chosen : place.tile;
            int page = position / perPage, inPage = position % perPage, column = inPage % at.size, row = inPage / at.size;
            float left = (page - scrolled) * (at.width + at.gap) + column * (at.cellWidth + at.gap);
            float top = row * (at.cellHeight + at.gap);
            float targetX = (left + at.cellWidth / 2f - at.width / 2f) * unit;
            float targetY = (at.height / 2f - (top + cartRoom / 2f)) * unit;
            float height = cartHeight;
            float pop = place.tile == (current.hovering >= 0 ? current.hovering : current.chosen) ? 1f : 0f;
            if (place.count > 0) {
                int columns = place.count == 1 ? 1 : 2, rows = place.count <= 2 ? 1 : 2;
                height = Math.min(cartHeight * MINI_SCALE, unit * Math.min(cartRoom * CART_FILL_HEIGHT / rows,
                        at.cellWidth * CART_FILL_WIDTH / (columns * modelAspect)));
                // Pack the group round its centre even in very wide tiles. Let each spring absorb the bump.
                targetX += (place.member % columns - (columns - 1) / 2f) * height * modelAspect / CART_FILL_WIDTH + pop * dx;
                targetY += ((rows - 1) / 2f - place.member / columns) * height / CART_FILL_HEIGHT + pop * dy;
                pop *= MINI_POP;
            } else if (hover && !overFolder) {
                height *= HOVER_SCALE;
                targetX += HOVER_OFFSET * at.cellWidth * unit;
                targetY += HOVER_OFFSET * cartRoom * unit;
            }
            if (zooming) {
                zoomSlot(slot, current, i, t, pivotX, pivotY, targetX, targetY, height, pop, at.width * unit / 2f);
                continue;
            }
            slot.height = height;
            slot.opacity = 1f;
            if (!slot.placed) {
                slot.x = targetX; slot.y = targetY; slot.placed = true;
            }
            if (dropping && page == current.chosen / perPage) {
                slot.y += height * 0.44f;
                slot.dropping = true;
            }
            slot.waiting = slot.dropping && dropStartMs != 0 && now - dropStartMs < inPage * DROP_GAP_MS * scale;
            if (slot.waiting) { moving = true; continue; }
            if (scale == 0f || (current.first && current.snap)) settle(slot, targetX, targetY, pop);
            else moving |= follow(slot, targetX, targetY, pop, column + place.member * MINI_STAGGER, step,
                    place.count > 0 ? height * modelAspect / CART_FILL_WIDTH : at.cellWidth * unit);
            if (slot.y <= targetY) slot.dropping = false;
        }
        current.first = false;
        current.snap = false;
        if (moving) requestFrame();
        if (cartHeight == 0f) return;

        // Shadows first (all at the back), then the carts; the seated one last, cut off at its slot.
        Slot seatedCart = null;
        for (int pass = 0; pass < 2; pass++) {
            for (Place place : current.places) {
                Slot slot = place.slot;
                boolean chosen = place.tile == current.chosen;
                if (chosen && seat >= 0f && place.count == 0) { seatedCart = slot; continue; }
                float height = slot.height;
                if (slot.waiting || height <= 0f || offScreen(slot, height, unit, at)) continue;
                if (slot.dropping) {
                    int top = Math.round(place.tile % perPage / at.size * (at.cellHeight + at.gap));
                    GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
                    GLES20.glScissor(0, 0, at.width, at.height - top);
                }
                pose(slot, height, 0f);
                if (chosen && place.count == 0) { model[12] += dx; model[13] += dy; }
                if (pass == 0) {
                    drawShadow(height, slot.opacity);
                } else {
                    float brightness = seat >= 0f ? 1f - (1f - SEATED_OTHERS) * Math.min(1f, seat / SEAT_SPIN) : 1f;
                    // Keep the lifted cart and the travelling members in front of the fading grid.
                    boolean front = place.tile == current.hovering || (zooming && slot.opacity == 1f);
                    if (front) GLES20.glDepthRangef(0f, 0.5f);
                    drawCart(slot, brightness, glint(slot, 0f), shine(slot), chosen ? sweep : 1f);
                    if (front) GLES20.glDepthRangef(0f, 1f);
                }
                if (slot.dropping) GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            }
        }
        if (seatedCart != null) drawSeated(seatedCart, cartHeight, seat, unit, at);
    }

    // Capture the actual spring pose on the GL thread. Only carts absent from one end fade.
    private static void zoomSlot(Slot slot, Grid grid, int index, float t, float px, float py,
                                 float x, float y, float height, float pop, float halfWidth) {
        if (grid.first) {
            float spread = grid.opening ? 0f : 1f + GameGrid.ZOOM_AWAY;
            slot.fromX = slot.placed ? slot.x : px + (x - px) * spread;
            slot.fromY = slot.placed ? slot.y : py + (y - py) * spread;
            slot.fromHeight = slot.height;
            slot.fromPop = slot.pop;
            slot.placed = true;
            slot.dropping = slot.waiting = false;
        }
        boolean leaving = index >= grid.destination.places.length;
        // Extra members on other pages must not all fly through the visible page.
        if ((leaving && Math.abs(slot.fromX) > halfWidth) || (slot.fromHeight == 0f && Math.abs(x) > halfWidth)) {
            slot.height = 0f;
            return;
        }
        if (leaving) {
            float spread = grid.opening ? 1f + GameGrid.ZOOM_AWAY : 0f;
            x = px + (slot.fromX - px) * spread;
            y = py + (slot.fromY - py) * spread;
            height = pop = 0f;
            slot.opacity = 1f - t;
        } else slot.opacity = slot.fromHeight == 0f ? t : 1f;
        slot.height = slot.fromHeight + (height - slot.fromHeight) * t;
        settle(slot, slot.fromX + (x - slot.fromX) * t, slot.fromY + (y - slot.fromY) * t,
                slot.fromPop + (pop - slot.fromPop) * t);
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /**
     * One frame of a cart's springs toward its tile (and forward, popped, when it is chosen); returns whether it is
     * still moving. Each column is a little looser than the one before, so a sliding page ripples.
     */
    private static boolean follow(Slot slot, float targetX, float targetY, float popTarget, float column, float step, float tileWidth) {
        float stiffness = FOLLOW_STIFFNESS * (1f - COLUMN_LOOSENESS * column);
        float damping = 2f * FOLLOW_DAMPING_RATIO * (float) Math.sqrt(stiffness);
        float popDamping = 2f * POP_DAMPING_RATIO * (float) Math.sqrt(POP_STIFFNESS);
        // two half steps: steadier springs at a low frame rate
        for (int half = 0; half < 2; half++) {
            float h = step / 2f;
            slot.vx += (stiffness * (targetX - slot.x) - damping * slot.vx) * h;
            slot.vy += (stiffness * (targetY - slot.y) - damping * slot.vy) * h;
            slot.x += slot.vx * h;
            slot.y += slot.vy * h;
            slot.popSpeed += (POP_STIFFNESS * (popTarget - slot.pop) - popDamping * slot.popSpeed) * h;
            slot.pop += slot.popSpeed * h;
        }
        // It leans into the way it goes, more the faster it goes (in tile widths a second)
        float tile = Math.max(tileWidth, 1e-3f);
        slot.lean = Math.max(-MAX_LEAN_DEGREES, Math.min(MAX_LEAN_DEGREES, slot.vx / tile * LEAN_PER_SPEED));
        boolean settled = Math.abs(targetX - slot.x) < SETTLED * tile && Math.abs(targetY - slot.y) < SETTLED * tile
            && Math.abs(slot.vx) < SETTLED * tile && Math.abs(slot.vy) < SETTLED * tile
            && Math.abs(popTarget - slot.pop) < SETTLED * 4f && Math.abs(slot.popSpeed) < SETTLED * 20f;
        if (settled) settle(slot, targetX, targetY, popTarget);
        return !settled;
    }

    private static void settle(Slot slot, float x, float y, float pop) {
        slot.x = x; slot.y = y; slot.vx = slot.vy = 0f; slot.pop = pop; slot.popSpeed = 0f; slot.lean = 0f;
    }

    /** A cart wholly beside the view (on another page): not drawn. */
    private boolean offScreen(Slot slot, float cartHeight, float unit, Layout at) {
        return Math.abs(slot.x) > at.width / 2f * unit + cartHeight * modelAspect;
    }

    /** Where the glint is on a cart: it moves with the cart's lean, its turn and its place across the screen. */
    private float glint(Slot slot, float turnDegrees) {
        return slot.x / (2f * HALF_HEIGHT * aspect) + (slot.lean + turnDegrees) / 90f;
    }

    /** The glint's brightness: faint at rest, bright while the cart leans or pops. */
    private static float shine(Slot slot) {
        return 0.28f + 0.72f * Math.min(1f, Math.abs(slot.lean) / 14f) + 0.25f * Math.max(0f, slot.pop);
    }

    /**
     * A cart's place, lean and size in the model matrix: its tile's place (followed on the spring), popped forward
     * when chosen, turned a further turnDegrees (seating).
     */
    private void pose(Slot slot, float cartHeight, float turnDegrees) {
        float pop = slot.pop;
        float scale = cartHeight * (1f + POP_BIGGER * pop);
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, slot.x, slot.y, -CAMERA_DISTANCE + POP_NEARER * cartHeight * pop);
        Matrix.rotateM(model, 0, REST_TIP_DEGREES - POP_LEAN_BACK_DEGREES * pop, 1f, 0f, 0f);
        Matrix.rotateM(model, 0, REST_TURN_DEGREES + slot.lean + turnDegrees, 0f, 1f, 0f);
        Matrix.rotateM(model, 0, -slot.lean * 0.18f, 0f, 0f, 1f);
        Matrix.scaleM(model, 0, scale, scale, scale);
        Matrix.translateM(model, 0, -centreX, -centreY, 0f);
    }

    /**
     * The chosen cart being seated: it spins once round, rising a little, then slides down into the slot that opened
     * across its tile; below the slot it is gone (cut off there), and the slot closes after it.
     */
    private void drawSeated(Slot slot, float cartHeight, float seat, float unit, Layout at) {
        float turn = 360f * smooth(seat / SEAT_SPIN);
        float rise = SEAT_RISE * cartHeight * (float) Math.sin(Math.PI * Math.min(1f, seat / SEAT_SPIN));
        float dropT = Math.max(0f, Math.min(1f, (seat - SEAT_SPIN) / SEAT_DROP));
        float slotY = slot.y - cartHeight * (0.5f - SLOT_FROM_BOTTOM);
        float drop = dropT * dropT * (cartHeight * (1f - SLOT_FROM_BOTTOM) + 0.02f);
        // the slot opens as the spin ends, and closes after the cart
        float open = smooth((seat - SEAT_SPIN * 0.6f) / (SEAT_SPIN * 0.4f)) * (1f - smooth((seat - SEAT_CLICK_AT) / SLOT_CLOSE));
        if (seat < SEAT_CLICK_AT + 0.02f) {
            float restY = slot.y, restPop = slot.pop;
            slot.y = restY + rise - drop;
            slot.pop = restPop * (1f - dropT);
            pose(slot, cartHeight, turn);
            // Once it drops, only what is above the slot: the cart sinks into it
            boolean sinking = dropT > 0f;
            if (sinking) {
                int slotPixels = Math.round(at.height / 2f + slotY / unit);
                GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
                GLES20.glScissor(0, Math.max(0, slotPixels), at.width, at.height);
            }
            drawCart(slot, 1f, glint(slot, turn), 1f, 1f);
            if (sinking) GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            slot.y = restY;
            slot.pop = restPop;
        }
        if (open > 0.01f) drawSlot(slot.x, slotY, cartHeight, open);
    }

    /** The slot: a dark line across the tile, a little wider than the cart, opening out and closing again. */
    private void drawSlot(float x, float y, float cartHeight, float open) {
        float halfWidth = cartHeight * modelAspect * SLOT_WIDTH / 2f * (0.6f + 0.4f * open);
        float halfThick = cartHeight * SLOT_THICKNESS / 2f;
        GLES20.glUseProgram(shadowProgram);
        GLES20.glUniformMatrix4fv(shadowProjection, 1, false, projection, 0);
        Matrix.setIdentityM(scratch, 0);
        Matrix.translateM(scratch, 0, 0f, 0f, -CAMERA_DISTANCE);
        GLES20.glUniformMatrix4fv(shadowPose, 1, false, scratch, 0);
        GLES20.glEnableVertexAttribArray(shadowPosition);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        flatQuad(shadowPosition, x - halfWidth, y - halfThick, x + halfWidth, y + halfThick);
        GLES20.glUniform4f(shadowColor, 0f, 0f, 0f, 0.78f * open);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisableVertexAttribArray(shadowPosition);
    }

    /** cartHeight: the carts' size, so the shadow keeps its distance from a smaller cart. */
    private void drawShadow(float cartHeight, float opacity) {
        GLES20.glUseProgram(shadowProgram);
        GLES20.glUniformMatrix4fv(shadowProjection, 1, false, projection, 0);
        vertices.position(0);
        GLES20.glEnableVertexAttribArray(shadowPosition);
        GLES20.glVertexAttribPointer(shadowPosition, 3, GLES20.GL_FLOAT, false, VERTEX_FLOATS * 4, vertices);
        indices.position(0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); // black with alpha, premultiplied
        for (int copy = 0; copy <= SHADOW_RING; copy++) {
            // The dark copy in the middle first, then the ring of lighter ones: each pixel keeps the first
            boolean core = copy == 0;
            double angle = 2 * Math.PI * copy / SHADOW_RING;
            float x = cartHeight * (SHADOW_RIGHT + (core ? 0f : SHADOW_BLUR * (float) Math.cos(angle)));
            float y = cartHeight * (-SHADOW_DOWN + (core ? 0f : SHADOW_BLUR * (float) Math.sin(angle)));
            Matrix.setIdentityM(scratch, 0);
            Matrix.translateM(scratch, 0, x, y, -SHADOW_BEHIND * cartHeight);
            Matrix.multiplyMM(shadowModel, 0, scratch, 0, model, 0);
            float dark = 1f - (core ? SHADOW_CORE : SHADOW_EDGE);
            GLES20.glUniformMatrix4fv(shadowPose, 1, false, shadowModel, 0);
            GLES20.glUniform4f(shadowColor, 0f, 0f, 0f, dark * opacity);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indices);
        }
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisableVertexAttribArray(shadowPosition);
    }

    private void drawCart(Slot slot, float brightness, float glint, float shine, float sweep) {
        if (slot.textureGeneration != generation) {
            slot.labelTexture = texture(slot.card.label);
            slot.backTexture = texture(slot.card.back);
            slot.textureGeneration = generation;
        }
        GLES20.glUseProgram(program);
        GLES20.glUniformMatrix4fv(projectionLocation, 1, false, projection, 0);
        GLES20.glUniformMatrix4fv(modelLocation, 1, false, model, 0);
        GLES20.glUniform1f(brightnessLocation, brightness);
        GLES20.glUniform1f(opacityLocation, slot.opacity);
        GLES20.glUniform1f(glintLocation, glint);
        GLES20.glUniform1f(sweepLocation, 1.7f * sweep - 0.16f);
        GLES20.glUniform1f(shineLocation, shine);
        GLES20.glUniform4fv(labelRectLocation, 1, labelRect, 0);
        GLES20.glUniform4fv(backRectLocation, 1, backRect, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, slot.backTexture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, slot.labelTexture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bodyTexture);
        int offset = 0;
        for (int i = 0; i < attributes.length; i++) {
            int location = attributes[i], size = ATTRIBUTE_SIZES[i];
            if (location >= 0) {
                vertices.position(offset);
                GLES20.glEnableVertexAttribArray(location);
                GLES20.glVertexAttribPointer(location, size, GLES20.GL_FLOAT, false, VERTEX_FLOATS * 4, vertices);
            }
            offset += size;
        }
        // A fading cart mixes with what is under it (premultiplied, as the shader writes it).
        boolean fading = slot.opacity < 1f;
        if (fading) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }
        indices.position(0);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indices);
        if (fading) GLES20.glDisable(GLES20.GL_BLEND);
        for (int location : attributes) {
            if (location >= 0) {
                GLES20.glDisableVertexAttribArray(location);
            }
        }
    }

    private void flatQuad(int position, float left, float bottom, float right, float top) {
        quad.position(0);
        quad.put(left).put(bottom).put(right).put(bottom).put(left).put(top).put(right).put(top);
        quad.position(0);
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad);
    }

    /** A linked shader program, or 0 when it fails (logged). Also the banner's (BannerView). */
    static int link(String vertexSource, String fragmentSource) {
        int vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSource);
        if (vertex == 0) return 0;
        int fragment = 0;
        try {
            fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource);
            if (fragment == 0) return 0;
            int linked = GLES20.glCreateProgram();
            if (linked == 0) {
                Log.e(TAG, "Could not create GL program: " + GLES20.glGetError());
                return 0;
            }
            GLES20.glAttachShader(linked, vertex);
            GLES20.glAttachShader(linked, fragment);
            GLES20.glLinkProgram(linked);
            GLES20.glDetachShader(linked, vertex);
            GLES20.glDetachShader(linked, fragment);
            int[] status = new int[1];
            GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] == 0) {
                Log.e(TAG, "Shader link failed: " + GLES20.glGetProgramInfoLog(linked));
                GLES20.glDeleteProgram(linked);
                return 0;
            }
            return linked;
        } finally {
            GLES20.glDeleteShader(vertex);
            if (fragment != 0) GLES20.glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        if (shader == 0) {
            Log.e(TAG, "Could not create shader " + type + ": " + GLES20.glGetError());
            return 0;
        }
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile failed: " + GLES20.glGetShaderInfoLog(shader));
            GLES20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }

    // --- the click -------------------------------------------------------------------------------

    private static final int CLICK_RATE = 44100;
    private static final float CLICK_SECONDS = 0.09f;
    private static final float CLICK_VOLUME = 0.30f;
    private static final short[] CLICK_SAMPLES = clickSamples();

    /**
     * A cart going into the console, softly: a muted tick (a short breath of noise and a mid tone, eased in over a
     * millisecond so it has no hard edge) over a low knock of the plastic, then a fainter second tick as the latch
     * catches.
     */
    private static short[] clickSamples() {
        int count = (int) (CLICK_RATE * CLICK_SECONDS);
        short[] samples = new short[count];
        int noise = 0x2545F491; // a fixed seed: the same click every time
        for (int i = 0; i < count; i++) {
            float t = (float) i / CLICK_RATE;
            noise = noise * 1664525 + 1013904223;
            float hiss = (noise >> 16) / 32768f;
            float value = tick(t, hiss, 1f);
            float second = t - 0.034f;
            if (second >= 0f) {
                value += tick(second, hiss, 0.40f);
            }
            value += 0.60f * (float) (Math.exp(-t / 0.016f) * Math.sin(2 * Math.PI * 240 * t));
            samples[i] = (short) (Math.max(-1f, Math.min(1f, value * CLICK_VOLUME)) * 32767);
        }
        return samples;
    }

    private static float tick(float t, float hiss, float level) {
        float attack = Math.min(1f, t / 0.0012f);
        return level * attack * (float) (0.28f * hiss * Math.exp(-t / 0.0030f)
            + 0.55f * Math.exp(-t / 0.007f) * Math.sin(2 * Math.PI * 1450 * t)
            + 0.12f * Math.exp(-t / 0.004f) * Math.sin(2 * Math.PI * 2900 * t));
    }

    private static void playClick() {
        try {
            AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(CLICK_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(CLICK_SAMPLES.length * 2)
                .build();
            track.write(CLICK_SAMPLES, 0, CLICK_SAMPLES.length);
            track.play();
            Log.i(TAG, "Click played");
            MAIN.postDelayed(track::release, 600);
        } catch (RuntimeException e) {
            // No sound is no loss: the cart still slots in
            Log.w(TAG, "No click: " + e);
        }
    }
}
