#include <jni.h>
#include <jawt.h>
#include <jawt_md.h>
#include <X11/Xatom.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/extensions/Xrender.h>
#include <dlfcn.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdio>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <initializer_list>
#include <mutex>
#include <stdexcept>
#include <thread>
#include <unordered_map>
#include <vector>
#include "naviamp_x11_geometry_timing.hpp"

// X11 presentation only: Core supplies pixels, scalar timelines, clipping, and visibility.
// Cached child-window pixmaps move or reveal without repainting the Compose parent surface.
namespace {
using Clock = std::chrono::steady_clock;

// X Shape has a stable C ABI but its development header is not present on every packaging host.
// Resolve the two presentation calls at runtime; rectangular clipping remains available without it.
constexpr int ShapeBounding = 0;
constexpr int ShapeInput = 2;
constexpr int ShapeSet = 0;
using ShapeQueryExtension = Bool (*)(Display*, int*, int*);
using ShapeCombineMask = void (*)(Display*, Window, int, int, int, Pixmap, int);

struct ShapeApi {
    void* library = nullptr;
    ShapeQueryExtension query = nullptr;
    ShapeCombineMask combineMask = nullptr;

    ShapeApi() {
        library = dlopen("libXext.so.6", RTLD_LAZY | RTLD_LOCAL);
        if (!library) return;
        query = reinterpret_cast<ShapeQueryExtension>(dlsym(library, "XShapeQueryExtension"));
        combineMask = reinterpret_cast<ShapeCombineMask>(dlsym(library, "XShapeCombineMask"));
    }

    ~ShapeApi() { if (library) dlclose(library); }
};

using naviamp::x11::Motion;
using naviamp::x11::untilIntegerChange;
using naviamp::x11::untilVisibilityChange;

// X11 geometry is integral. Cache only native operations; Core's timelines still run
// unchanged, including fractional positions that have not crossed the next pixel yet.
struct WindowGeometry {
    int x = 0, y = 0, width = 0, height = 0;
    bool initialized = false;

    void apply(Display* display, Window window, int nextX, int nextY, int nextWidth, int nextHeight) {
        if (initialized && x == nextX && y == nextY && width == nextWidth && height == nextHeight) return;
        if (initialized && width == nextWidth && height == nextHeight) {
            XMoveWindow(display, window, nextX, nextY);
        } else {
            XMoveResizeWindow(display, window, nextX, nextY, nextWidth, nextHeight);
        }
        x = nextX; y = nextY; width = nextWidth; height = nextHeight; initialized = true;
    }
};

struct Layer {
    Window clip = 0;
    Window pixels = 0;
    Pixmap pixmap = 0;
    int imageWidth = 1;
    int imageHeight = 1;
    double height = 1.0;
    bool visible = false;
    WindowGeometry clipGeometry;
    WindowGeometry pixelGeometry;
    Motion x;
    Motion left;
    Motion right;
    Motion top;
};

struct X11RasterRegion {
    Display* display = nullptr;
    Window parent = 0;
    Visual* visual = nullptr;
    int depth = 0;
    Colormap colormap = 0;
    Window outer = 0;
    Window viewport = 0;
    WindowGeometry outerGeometry;
    WindowGeometry viewportGeometry;
    std::vector<Layer> layers;
    double clipX = 0.0;
    double clipY = 0.0;
    double clipWidth = 1.0;
    double clipHeight = 1.0;
    double viewportX = 0.0;
    double viewportY = 0.0;
    double viewportWidth = 1.0;
    double viewportHeight = 1.0;
    double cornerRadius = 0.0;
    int shapedWidth = 0;
    int shapedHeight = 0;
    int shapedRadius = -1;
    ShapeApi shape;
    bool shapeAvailable = false;
    Clock::time_point started = Clock::now();
    std::mutex mutex;
    std::condition_variable changed;
    bool stopping = false;
    unsigned long long revision = 0;
    bool diagnostics = [] {
        const char* value = std::getenv("NAVIAMP_RASTER_DIAGNOSTICS");
        return value && std::strcmp(value, "true") == 0;
    }();
    std::thread animator;

    X11RasterRegion(Display* nextDisplay, Window nextParent, Visual* nextVisual, int nextDepth)
        : display(nextDisplay), parent(nextParent), visual(nextVisual), depth(nextDepth) {
        int shapeEvent = 0;
        int shapeError = 0;
        shapeAvailable = shape.query && shape.combineMask && shape.query(display, &shapeEvent, &shapeError);
        if (!shapeAvailable) {
            throw std::runtime_error("The X Shape extension is required for raster clipping and input passthrough");
        }
        XSetWindowAttributes attributes{};
        colormap = XCreateColormap(display, parent, visual, AllocNone);
        attributes.colormap = colormap;
        attributes.border_pixel = 0;
        attributes.background_pixel = 0;
        attributes.event_mask = 0;
        outer = XCreateWindow(display, parent, 0, 0, 1, 1, 0, depth, InputOutput, visual,
            CWColormap | CWBorderPixel | CWBackPixel | CWEventMask, &attributes);
        if (!outer) throw std::runtime_error("Could not create X11 raster region");
        clearInput(outer);
        viewport = child(outer);
        if (!viewport) throw std::runtime_error("Could not create X11 raster viewport");
        XMapWindow(display, viewport);
        XMapWindow(display, outer);
        XFlush(display);
        animator = std::thread([this] { animate(); });
    }

    ~X11RasterRegion() {
        {
            std::lock_guard lock(mutex);
            stopping = true;
        }
        changed.notify_one();
        if (animator.joinable()) animator.join();
        XLockDisplay(display);
        clearLayers();
        if (viewport) XDestroyWindow(display, viewport);
        if (outer) XDestroyWindow(display, outer);
        if (colormap) XFreeColormap(display, colormap);
        XFlush(display);
        XUnlockDisplay(display);
    }

    void clearLayers() {
        for (auto& layer : layers) {
            if (layer.pixmap) XFreePixmap(display, layer.pixmap);
            if (layer.clip) XDestroyWindow(display, layer.clip);
        }
        layers.clear();
    }

    Window child(Window parentWindow) {
        XSetWindowAttributes attributes{};
        attributes.colormap = colormap;
        attributes.border_pixel = 0;
        attributes.background_pixel = 0;
        attributes.event_mask = 0;
        const Window result = XCreateWindow(display, parentWindow, 0, 0, 1, 1, 0, depth, InputOutput, visual,
            CWColormap | CWBorderPixel | CWBackPixel | CWEventMask, &attributes);
        clearInput(result);
        return result;
    }

    void clearInput(Window window) {
        if (!shapeAvailable || !window) return;
        Pixmap empty = XCreatePixmap(display, window, 1, 1, 1);
        GC gc = XCreateGC(display, empty, 0, nullptr);
        XSetForeground(display, gc, 0);
        XFillRectangle(display, empty, gc, 0, 0, 1, 1);
        shape.combineMask(display, window, ShapeInput, 0, 0, empty, ShapeSet);
        XFreeGC(display, gc);
        XFreePixmap(display, empty);
    }

    void ensureLayers(size_t count) {
        if (layers.size() == count) return;
        clearLayers();
        layers.resize(count);
        for (auto& layer : layers) {
            layer.clip = child(viewport);
            layer.pixels = child(layer.clip);
            if (!layer.clip || !layer.pixels) throw std::runtime_error("Could not create X11 raster layer");
            XMapWindow(display, layer.pixels);
        }
    }

    void upload(Layer& layer, int width, int height, const std::vector<unsigned char>& bytes) {
        if (bytes.empty()) return;
        if (bytes.size() != static_cast<size_t>(width * height * 4)) {
            throw std::runtime_error("Invalid X11 raster pixel buffer");
        }
        if (layer.pixmap) XFreePixmap(display, layer.pixmap);
        layer.imageWidth = std::max(1, width);
        layer.imageHeight = std::max(1, height);
        layer.pixmap = XCreatePixmap(display, layer.pixels, layer.imageWidth, layer.imageHeight, depth);
        if (!layer.pixmap) throw std::runtime_error("Could not allocate X11 raster pixmap");
        auto* data = static_cast<char*>(std::malloc(bytes.size()));
        if (!data) throw std::bad_alloc();
        std::memcpy(data, bytes.data(), bytes.size());
        XImage* image = XCreateImage(display, visual, depth, ZPixmap, 0, data,
            layer.imageWidth, layer.imageHeight, 32, layer.imageWidth * 4);
        if (!image) { std::free(data); throw std::runtime_error("Could not create X11 raster image"); }
        GC gc = XCreateGC(display, layer.pixmap, 0, nullptr);
        XPutImage(display, layer.pixmap, gc, image, 0, 0, 0, 0, layer.imageWidth, layer.imageHeight);
        XFreeGC(display, gc);
        XDestroyImage(image);
        XSetWindowBackgroundPixmap(display, layer.pixels, layer.pixmap);
        layer.pixelGeometry.apply(display, layer.pixels, 0, 0, layer.imageWidth, layer.imageHeight);
        XClearWindow(display, layer.pixels);
    }

    bool configure(double elapsedMillis, double& nextIntegerChange) {
        nextIntegerChange = std::numeric_limits<double>::infinity();
        const int outerWidth = std::max(1, static_cast<int>(std::lround(clipWidth)));
        const int outerHeight = std::max(1, static_cast<int>(std::lround(clipHeight)));
        const int contentWidth = std::max(1, static_cast<int>(std::lround(viewportWidth)));
        const int contentHeight = std::max(1, static_cast<int>(std::lround(viewportHeight)));
        outerGeometry.apply(display, outer,
            static_cast<int>(std::lround(clipX)), static_cast<int>(std::lround(clipY)),
            outerWidth, outerHeight);
        viewportGeometry.apply(display, viewport,
            static_cast<int>(std::lround(viewportX)), static_cast<int>(std::lround(viewportY)),
            contentWidth, contentHeight);
        applyShapes(contentWidth, contentHeight);
        bool active = false;
        for (auto& layer : layers) {
            const double x = layer.x.at(elapsedMillis);
            const double left = layer.left.at(elapsedMillis);
            const double right = layer.right.at(elapsedMillis);
            const double top = layer.top.at(elapsedMillis);
            active = active || layer.x.active(elapsedMillis) || layer.left.active(elapsedMillis) ||
                layer.right.active(elapsedMillis) || layer.top.active(elapsedMillis);
            const Motion zero;
            nextIntegerChange = std::min({nextIntegerChange,
                untilIntegerChange(layer.left, zero, elapsedMillis),
                untilIntegerChange(layer.right, layer.left, elapsedMillis),
                untilVisibilityChange(layer.right, layer.left, elapsedMillis),
                untilIntegerChange(layer.x, layer.left, elapsedMillis),
                untilIntegerChange(layer.top, zero, elapsedMillis),
                untilIntegerChange(layer.x, zero, elapsedMillis)});
            // A layer's window hides every layer under it, transparent pixels included, so it
            // covers no more than its own pixels inside the clip.
            const int imageLeft = static_cast<int>(std::lround(x));
            const int imageTop = static_cast<int>(std::lround(top));
            const int clipLeft = std::max(static_cast<int>(std::lround(left)), imageLeft);
            const int clipRight = std::min(static_cast<int>(std::lround(right)), imageLeft + layer.imageWidth);
            if (clipRight <= clipLeft || layer.height <= 0.0) {
                if (layer.visible) {
                    XUnmapWindow(display, layer.clip);
                    layer.visible = false;
                }
                continue;
            }
            layer.clipGeometry.apply(display, layer.clip, clipLeft, imageTop, clipRight - clipLeft, layer.imageHeight);
            layer.pixelGeometry.apply(display, layer.pixels, imageLeft - clipLeft, 0, layer.imageWidth, layer.imageHeight);
            // Map after placing, so a layer never flashes at its previous place.
            if (!layer.visible) {
                XMapWindow(display, layer.clip);
                layer.visible = true;
            }
        }
        XFlush(display);
        return active;
    }

    void applyShapes(int contentWidth, int contentHeight) {
        if (!shapeAvailable) return;
        if (contentWidth == shapedWidth && contentHeight == shapedHeight &&
            static_cast<int>(std::lround(cornerRadius)) == shapedRadius) return;
        shapedWidth = contentWidth;
        shapedHeight = contentHeight;
        shapedRadius = std::clamp(static_cast<int>(std::lround(cornerRadius)), 0,
            std::min(contentWidth, contentHeight) / 2);

        Pixmap bounds = XCreatePixmap(display, viewport, contentWidth, contentHeight, 1);
        GC gc = XCreateGC(display, bounds, 0, nullptr);
        XSetForeground(display, gc, 0);
        XFillRectangle(display, bounds, gc, 0, 0, contentWidth, contentHeight);
        XSetForeground(display, gc, 1);
        if (shapedRadius == 0) {
            XFillRectangle(display, bounds, gc, 0, 0, contentWidth, contentHeight);
        } else {
            const int diameter = shapedRadius * 2;
            XFillRectangle(display, bounds, gc, shapedRadius, 0,
                std::max(1, contentWidth - diameter), contentHeight);
            XFillRectangle(display, bounds, gc, 0, shapedRadius,
                contentWidth, std::max(1, contentHeight - diameter));
            XFillArc(display, bounds, gc, 0, 0, diameter, diameter, 0, 360 * 64);
            XFillArc(display, bounds, gc, contentWidth - diameter, 0, diameter, diameter, 0, 360 * 64);
            XFillArc(display, bounds, gc, 0, contentHeight - diameter, diameter, diameter, 0, 360 * 64);
            XFillArc(display, bounds, gc, contentWidth - diameter, contentHeight - diameter,
                diameter, diameter, 0, 360 * 64);
        }
        shape.combineMask(display, viewport, ShapeBounding, 0, 0, bounds, ShapeSet);
        XFreeGC(display, gc);
        XFreePixmap(display, bounds);

    }

    void animate() {
        std::unique_lock lock(mutex);
        unsigned long long handledRevision = 0;
        while (!stopping) {
            changed.wait(lock, [this, &handledRevision] { return stopping || revision != handledRevision; });
            if (stopping) break;
            int frames = 0;
            while (!stopping) {
                handledRevision = revision;
                const double elapsed = std::chrono::duration<double, std::milli>(Clock::now() - started).count();
                XLockDisplay(display);
                double nextIntegerChange;
                const bool active = configure(elapsed, nextIntegerChange);
                XUnlockDisplay(display);
                ++frames;
                if (!active) break;
                // A new shared submission interrupts this native wait immediately.
                changed.wait_for(lock, std::chrono::milliseconds(static_cast<long long>(
                    std::max(1.0, std::ceil(nextIntegerChange + 0.000001)))),
                    [this, &handledRevision] { return stopping || revision != handledRevision; });
            }
            if (diagnostics) {
                std::fprintf(stderr, "NaviampRaster X11 region=%p frames=%d revision=%llu\n",
                    static_cast<void*>(this), frames, handledRevision);
            }
        }
    }
};

std::vector<double> doubles(JNIEnv* env, jdoubleArray array) {
    std::vector<double> result(env->GetArrayLength(array));
    env->GetDoubleArrayRegion(array, 0, static_cast<jsize>(result.size()), result.data());
    return result;
}

std::vector<unsigned char> bytes(JNIEnv* env, jbyteArray array) {
    if (!array) return {};
    std::vector<unsigned char> result(env->GetArrayLength(array));
    env->GetByteArrayRegion(array, 0, static_cast<jsize>(result.size()), reinterpret_cast<jbyte*>(result.data()));
    return result;
}

void report(JNIEnv* env, const std::exception& error) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}

struct ParentInfo { Display* display = nullptr; Window drawable = 0; VisualID visualId = 0; int depth = 0; };

ParentInfo parentFor(JNIEnv* env, jobject component) {
    JAWT awt{};
    awt.version = JAWT_VERSION_9;
    if (!JAWT_GetAWT(env, &awt)) return {};
    auto surface = awt.GetDrawingSurface(env, component);
    if (!surface) return {};
    ParentInfo result;
    if (!(surface->Lock(surface) & JAWT_LOCK_ERROR)) {
        auto info = surface->GetDrawingSurfaceInfo(surface);
        if (info && info->platformInfo) {
            auto* x11 = static_cast<JAWT_X11DrawingSurfaceInfo*>(info->platformInfo);
            result = {x11->display, static_cast<Window>(x11->drawable), x11->visualID, x11->depth};
        }
        if (info) surface->FreeDrawingSurfaceInfo(info);
        surface->Unlock(surface);
    }
    awt.FreeDrawingSurface(surface);
    return result;
}

Motion motion(JNIEnv* env, double value, jobjectArray valuesArray, jobjectArray timesArray,
    const std::vector<jboolean>& repeats, int index) {
    Motion result;
    result.value = value;
    auto values = static_cast<jdoubleArray>(env->GetObjectArrayElement(valuesArray, index));
    auto times = static_cast<jdoubleArray>(env->GetObjectArrayElement(timesArray, index));
    result.values = doubles(env, values);
    result.times = doubles(env, times);
    result.repeat = repeats[index];
    env->DeleteLocalRef(values);
    env->DeleteLocalRef(times);
    if (result.values.size() != result.times.size() || (!result.values.empty() && result.values.size() < 2)) {
        throw std::runtime_error("Invalid X11 raster timeline");
    }
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL Java_app_naviamp_ui_LinuxRasterNative_create(
    JNIEnv* env, jobject, jobject component) {
    try {
        const auto parent = parentFor(env, component);
        if (!parent.display || !parent.drawable) return 0;
        XLockDisplay(parent.display);
        X11RasterRegion* region = nullptr;
        try {
            XVisualInfo query{};
            query.visualid = parent.visualId;
            int visualCount = 0;
            XVisualInfo* parentVisuals = XGetVisualInfo(parent.display, VisualIDMask, &query, &visualCount);
            if (!parentVisuals || visualCount == 0) {
                if (parentVisuals) XFree(parentVisuals);
                throw std::runtime_error("Could not identify the X11 parent visual");
            }
            const XVisualInfo match = parentVisuals[0];
            const int screen = match.screen;
            XFree(parentVisuals);
            const auto* format = XRenderFindVisualFormat(parent.display, match.visual);
            if (!format || format->type != PictTypeDirect || format->depth != 32 ||
                format->direct.alpha != 24 || format->direct.alphaMask != 255 ||
                format->direct.red != 16 || format->direct.redMask != 255 ||
                format->direct.green != 8 || format->direct.greenMask != 255 ||
                format->direct.blue != 0 || format->direct.blueMask != 255) {
                throw std::runtime_error("The X11 raster parent must preserve premultiplied ARGB32 pixels");
            }
            char compositorSelection[32];
            std::snprintf(compositorSelection, sizeof(compositorSelection), "_NET_WM_CM_S%d", screen);
            const Atom compositor = XInternAtom(parent.display, compositorSelection, True);
            if (compositor == None || XGetSelectionOwner(parent.display, compositor) == None) {
                throw std::runtime_error("An active X11 compositing manager is required for transparent raster layers");
            }
            region = new X11RasterRegion(parent.display, parent.drawable, match.visual, match.depth);
            // This parent is an adapter-owned transparent AWT window. Its native input region
            // must be empty as well as the raster children, so Core retains all pointer input.
            region->clearInput(parent.drawable);
            if (region->diagnostics) {
                std::fprintf(stderr, "NaviampRaster X11 parent=0x%lx visual=0x%lx depth=%d alpha=%d/0x%x screen=%d compositor=0x%lx\n",
                    parent.drawable, match.visualid, match.depth, format->direct.alpha,
                    format->direct.alphaMask, screen, XGetSelectionOwner(parent.display, compositor));
            }
        }
        catch (...) { XUnlockDisplay(parent.display); throw; }
        XUnlockDisplay(parent.display);
        return reinterpret_cast<jlong>(region);
    } catch (const std::exception& error) { report(env, error); return 0; }
}

extern "C" JNIEXPORT void JNICALL Java_app_naviamp_ui_LinuxRasterNative_present(
    JNIEnv* env, jobject, jlong handle, jdoubleArray regionArray, jobjectArray pixelArrays,
    jintArray widthsArray, jintArray heightsArray, jobjectArray geometryArray,
    jobjectArray valuesArray, jobjectArray timesArray, jbooleanArray repeatArray, jboolean restart) {
    try {
        auto* region = reinterpret_cast<X11RasterRegion*>(handle);
        if (!region) throw std::runtime_error("Missing X11 raster region");
        const auto geometry = doubles(env, regionArray);
        if (geometry.size() != 9) throw std::runtime_error("Invalid X11 region geometry");
        const int count = env->GetArrayLength(pixelArrays);
        std::vector<jint> widths(count), heights(count);
        std::vector<jboolean> repeats(count * 4);
        env->GetIntArrayRegion(widthsArray, 0, count, widths.data());
        env->GetIntArrayRegion(heightsArray, 0, count, heights.data());
        env->GetBooleanArrayRegion(repeatArray, 0, count * 4, repeats.data());
        std::lock_guard lock(region->mutex);
        XLockDisplay(region->display);
        try {
            region->clipX = geometry[0]; region->clipY = geometry[1];
            region->clipWidth = geometry[2]; region->clipHeight = geometry[3];
            region->viewportX = geometry[4]; region->viewportY = geometry[5];
            region->viewportWidth = geometry[6]; region->viewportHeight = geometry[7];
            region->cornerRadius = geometry[8];
            region->ensureLayers(static_cast<size_t>(count));
            for (int index = 0; index < count; ++index) {
                auto pixels = static_cast<jbyteArray>(env->GetObjectArrayElement(pixelArrays, index));
                if (pixels) {
                    region->upload(region->layers[index], widths[index], heights[index], bytes(env, pixels));
                    env->DeleteLocalRef(pixels);
                }
                if (restart) {
                    auto raw = static_cast<jdoubleArray>(env->GetObjectArrayElement(geometryArray, index));
                    const auto layerGeometry = doubles(env, raw);
                    env->DeleteLocalRef(raw);
                    if (layerGeometry.size() != 5) throw std::runtime_error("Invalid X11 layer geometry");
                    auto& layer = region->layers[index];
                    layer.height = layerGeometry[4];
                    layer.x = motion(env, layerGeometry[0], valuesArray, timesArray, repeats, index * 4);
                    layer.left = motion(env, layerGeometry[2], valuesArray, timesArray, repeats, index * 4 + 1);
                    layer.right = motion(env, layerGeometry[3], valuesArray, timesArray, repeats, index * 4 + 2);
                    layer.top = motion(env, layerGeometry[1], valuesArray, timesArray, repeats, index * 4 + 3);
                }
            }
            if (restart) region->started = Clock::now();
            ++region->revision;
            if (region->diagnostics) {
                int motions = 0;
                for (const auto& layer : region->layers) {
                    motions += !layer.x.values.empty();
                    motions += !layer.left.values.empty();
                    motions += !layer.right.values.empty();
                    motions += !layer.top.values.empty();
                }
                std::fprintf(stderr, "NaviampRaster X11 present region=%p layers=%d motions=%d restart=%d\n",
                    static_cast<void*>(region), count, motions, restart ? 1 : 0);
            }
            XMapWindow(region->display, region->outer);
            XFlush(region->display);
        } catch (...) { XUnlockDisplay(region->display); throw; }
        XUnlockDisplay(region->display);
        region->changed.notify_one();
    } catch (const std::exception& error) { report(env, error); }
}

namespace {
bool readLongs(Display* display, Window window, Atom property, Atom type, std::vector<unsigned long>& values) {
    Atom actualType = None;
    int format = 0;
    unsigned long count = 0, remaining = 0;
    unsigned char* data = nullptr;
    const bool found = XGetWindowProperty(display, window, property, 0, 65536, False, type,
        &actualType, &format, &count, &remaining, &data) == Success && actualType == type && format == 32;
    values.clear();
    if (found && data) {
        const auto* longs = reinterpret_cast<const unsigned long*>(data);
        values.assign(longs, longs + count);
    }
    if (data) XFree(data);
    return found;
}

// The window manager's client is the nearest ancestor-or-self carrying WM_STATE.
Window managedClient(Display* display, Window window) {
    const Atom wmState = XInternAtom(display, "WM_STATE", False);
    std::vector<unsigned long> state;
    for (Window current = window; current;) {
        if (readLongs(display, current, wmState, wmState, state)) return current;
        Window root = 0, parent = 0;
        Window* children = nullptr;
        unsigned int count = 0;
        const Status found = XQueryTree(display, current, &root, &parent, &children, &count);
        if (children) XFree(children);
        if (!found || !parent || parent == root) return 0;
        current = parent;
    }
    return 0;
}

// Returns the window group, or 0 when the hints name none.
Window windowGroup(Display* display, Window window) {
    XWMHints* hints = XGetWMHints(display, window);
    const Window group = hints && (hints->flags & WindowGroupHint) ? hints->window_group : 0;
    if (hints) XFree(hints);
    return group;
}

void setWindowGroup(Display* display, Window window, Window group) {
    XWMHints* hints = XGetWMHints(display, window);
    XWMHints fresh{};
    XWMHints* target = hints ? hints : &fresh;
    target->flags |= WindowGroupHint;
    target->window_group = group;
    XSetWMHints(display, window, target);
    if (hints) XFree(hints);
}

void setAtoms(Display* display, Window window, const char* property, std::initializer_list<const char*> names) {
    std::vector<unsigned long> values;
    for (const char* name : names) values.push_back(XInternAtom(display, name, False));
    XChangeProperty(display, window, XInternAtom(display, property, False), XA_ATOM, 32, PropModeReplace,
        reinterpret_cast<const unsigned char*>(values.data()), static_cast<int>(values.size()));
}

void setTransientFor(Display* display, Window window, Window parent) {
    std::vector<unsigned long> values;
    if (readLongs(display, window, XA_WM_TRANSIENT_FOR, XA_WINDOW, values) && values.size() == 1 && values[0] == parent) {
        return;
    }
    const unsigned long value = parent;
    XChangeProperty(display, window, XA_WM_TRANSIENT_FOR, XA_WINDOW, 32, PropModeReplace,
        reinterpret_cast<const unsigned char*>(&value), 1);
}

// The top-level client AWT creates for a window: the highest ancestor-or-self carrying WM_CLASS.
// It is found before the window manager has mapped it; window manager frames carry no WM_CLASS.
Window toplevelClient(Display* display, Window window) {
    Window client = 0;
    for (Window current = window; current;) {
        XClassHint hint{};
        if (XGetClassHint(display, current, &hint)) {
            client = current;
            if (hint.res_name) XFree(hint.res_name);
            if (hint.res_class) XFree(hint.res_class);
        }
        Window root = 0, parent = 0;
        Window* children = nullptr;
        unsigned int count = 0;
        const Status found = XQueryTree(display, current, &root, &parent, &children, &count);
        if (children) XFree(children);
        if (!found || !parent || parent == root) break;
        current = parent;
    }
    return client;
}

// libxcb has a stable C ABI and is loaded at runtime, like the Shape extension. Its connection
// reports protocol errors as events, so a window destroyed under the watcher cannot reach AWT's
// process-wide Xlib error handler from a thread the JVM does not know.
struct XcbApi {
    using Connect = void* (*)(const char*, int*);
    using HasError = int (*)(void*);
    using ChangeAttributes = unsigned int (*)(void*, uint32_t, uint32_t, const uint32_t*);
    using ChangeProperty = unsigned int (*)(void*, uint8_t, uint32_t, uint32_t, uint32_t, uint8_t, uint32_t, const void*);
    using GetProperty = unsigned int (*)(void*, uint8_t, uint32_t, uint32_t, uint32_t, uint32_t, uint32_t);
    using GetPropertyReply = void* (*)(void*, unsigned int, void**);
    using PropertyValue = void* (*)(const void*);
    using PropertyLength = int (*)(const void*);
    using Flush = int (*)(void*);
    using WaitForEvent = void* (*)(void*);

    void* library = nullptr;
    Connect connect = nullptr;
    HasError hasError = nullptr;
    ChangeAttributes changeAttributes = nullptr;
    ChangeProperty changeProperty = nullptr;
    GetProperty getProperty = nullptr;
    GetPropertyReply getPropertyReply = nullptr;
    PropertyValue propertyValue = nullptr;
    PropertyLength propertyLength = nullptr;
    Flush flush = nullptr;
    WaitForEvent waitForEvent = nullptr;

    XcbApi() {
        library = dlopen("libxcb.so.1", RTLD_LAZY | RTLD_LOCAL);
        if (!library) return;
        connect = reinterpret_cast<Connect>(dlsym(library, "xcb_connect"));
        hasError = reinterpret_cast<HasError>(dlsym(library, "xcb_connection_has_error"));
        changeAttributes = reinterpret_cast<ChangeAttributes>(dlsym(library, "xcb_change_window_attributes"));
        changeProperty = reinterpret_cast<ChangeProperty>(dlsym(library, "xcb_change_property"));
        getProperty = reinterpret_cast<GetProperty>(dlsym(library, "xcb_get_property"));
        getPropertyReply = reinterpret_cast<GetPropertyReply>(dlsym(library, "xcb_get_property_reply"));
        propertyValue = reinterpret_cast<PropertyValue>(dlsym(library, "xcb_get_property_value"));
        propertyLength = reinterpret_cast<PropertyLength>(dlsym(library, "xcb_get_property_value_length"));
        flush = reinterpret_cast<Flush>(dlsym(library, "xcb_flush"));
        waitForEvent = reinterpret_cast<WaitForEvent>(dlsym(library, "xcb_wait_for_event"));
    }

    bool available() const {
        return connect && hasError && changeAttributes && changeProperty && getProperty &&
            getPropertyReply && propertyValue && propertyLength && flush && waitForEvent;
    }
};

// AWT names a window's Java owner as its WM_TRANSIENT_FOR again at every ICCCM state change
// (XWindowPeer.stateChanged), including the first map, which it requests asynchronously. A
// write made once after show can therefore be lost. The keeper watches each overlay client on
// its own connection and names the hub again whenever WM_TRANSIENT_FOR or WM_STATE changes.
class TransientKeeper {
public:
    static TransientKeeper& instance() {
        static auto* keeper = new TransientKeeper(); // Lives until exit; its thread never joins.
        return *keeper;
    }

    // Returns false when the keeper cannot run; the caller then writes the property itself.
    bool keep(Display* display, Window window, Window parent) {
        if (!start(display)) return false;
        {
            std::lock_guard lock(mutex);
            auto& kept = parents[static_cast<uint32_t>(window)];
            if (kept == static_cast<uint32_t>(parent)) return true; // Already watched.
            kept = static_cast<uint32_t>(parent);
        }
        const uint32_t mask = EventMaskStructureNotify | EventMaskPropertyChange;
        xcb.changeAttributes(connection, static_cast<uint32_t>(window), WindowAttributeEventMask, &mask);
        assertParent(static_cast<uint32_t>(window), static_cast<uint32_t>(parent));
        xcb.flush(connection);
        return true;
    }

private:
    static constexpr uint32_t WindowAttributeEventMask = 1u << 11;
    static constexpr uint32_t EventMaskStructureNotify = 1u << 17;
    static constexpr uint32_t EventMaskPropertyChange = 1u << 22;
    static constexpr uint8_t DestroyNotifyEvent = 17;
    static constexpr uint8_t PropertyNotifyEvent = 28;

    XcbApi xcb;
    std::mutex startMutex;
    bool started = false;
    void* connection = nullptr;
    uint32_t stateAtom = 0;
    std::mutex mutex;
    std::unordered_map<uint32_t, uint32_t> parents;

    bool start(Display* display) {
        std::lock_guard lock(startMutex);
        if (started) return connection != nullptr;
        started = true;
        if (!xcb.available()) return false;
        stateAtom = static_cast<uint32_t>(XInternAtom(display, "WM_STATE", False));
        int screen = 0;
        void* next = xcb.connect(DisplayString(display), &screen);
        if (!next || xcb.hasError(next)) return false;
        connection = next;
        std::thread([this] { run(); }).detach();
        return true;
    }

    void assertParent(uint32_t window, uint32_t parent) {
        const unsigned int cookie = xcb.getProperty(connection, 0, window, XA_WM_TRANSIENT_FOR, XA_WINDOW, 0, 1);
        void* error = nullptr;
        void* reply = xcb.getPropertyReply(connection, cookie, &error);
        if (error) std::free(error);
        if (!reply) return; // The window is gone.
        uint32_t current = 0;
        if (xcb.propertyLength(reply) >= 4) std::memcpy(&current, xcb.propertyValue(reply), sizeof(current));
        std::free(reply);
        if (current == parent) return;
        xcb.changeProperty(connection, 0, window, XA_WM_TRANSIENT_FOR, XA_WINDOW, 32, 1, &parent);
    }

    // keep() reads a reply on this connection from another thread, which can move an overlay's
    // notification into libxcb's queue while the socket stays idle. xcb_wait_for_event waits on that
    // queue, not the socket, so a queued rewrite is never left unanswered.
    void run() {
        while (auto* event = static_cast<uint8_t*>(xcb.waitForEvent(connection))) {
            const uint8_t type = event[0] & 0x7f;
            uint32_t window = 0;
            if (type == PropertyNotifyEvent || type == DestroyNotifyEvent) {
                std::memcpy(&window, event + (type == PropertyNotifyEvent ? 4 : 8), sizeof(window));
            }
            uint32_t parent = 0;
            if (type == DestroyNotifyEvent) {
                std::lock_guard lock(mutex);
                parents.erase(window);
            } else if (type == PropertyNotifyEvent) {
                uint32_t atom = 0;
                std::memcpy(&atom, event + 8, sizeof(atom));
                if (atom == XA_WM_TRANSIENT_FOR || atom == stateAtom) {
                    std::lock_guard lock(mutex);
                    const auto found = parents.find(window);
                    if (found != parents.end()) parent = found->second;
                }
            }
            std::free(event);
            if (parent) {
                assertParent(window, parent);
                xcb.flush(connection);
            }
        }
    }
};

// Plasma's task manager activates a task's transient instead of the task itself, and the
// window manager will not activate an input-less overlay, so an overlay that is a transient
// of the owner blocks taskbar activation. A transient for the owner's window group names no
// parent (NETWM 7.3), but the window manager attaches each group transient to the group's
// earlier group transients rather than to the owner, a chain that it does not repair when
// one of them goes. So one transparent, input-less hub per owner is the only group transient:
// a utility window, which the window manager keeps above its group, unlike a non-modal
// dialog. The overlays are ordinary transients of the hub, which carries them with the owner
// across desktops, minimizing and stacking.
struct GroupHub {
    Display* display = nullptr;
    Window owner = 0;
    Window hub = 0;
    Window leader = 0;
    Colormap colormap = 0;
};
GroupHub groupHub;

Window ensureHub(X11RasterRegion& region, Window owner) {
    Display* display = region.display;
    const Window root = DefaultRootWindow(display);
    if (groupHub.display == display && groupHub.owner != owner) {
        if (groupHub.hub) XDestroyWindow(display, groupHub.hub);
        if (groupHub.leader) XDestroyWindow(display, groupHub.leader);
        if (groupHub.colormap) XFreeColormap(display, groupHub.colormap);
        groupHub = GroupHub{};
    }
    if (groupHub.display != display) groupHub = GroupHub{display, owner};
    // The window manager reads WM_HINTS when it handles each change notification, so a value
    // that is changed and then restored can reach it as no change at all. The owner joins a
    // group led by a new, never-mapped window whenever its hints lost it, and the hub follows,
    // so the hub always joins after the owner: group transients attach to earlier members.
    if (!groupHub.leader || windowGroup(display, owner) != groupHub.leader) {
        XSetWindowAttributes attributes{};
        attributes.override_redirect = True;
        const Window leader = XCreateWindow(display, root, -1, -1, 1, 1, 0, 0, InputOnly, CopyFromParent,
            CWOverrideRedirect, &attributes);
        if (!leader) return 0;
        setWindowGroup(display, owner, leader);
        if (groupHub.hub) setWindowGroup(display, groupHub.hub, leader);
        if (groupHub.leader) XDestroyWindow(display, groupHub.leader);
        groupHub.leader = leader;
    }
    if (!groupHub.hub) {
        groupHub.colormap = XCreateColormap(display, root, region.visual, AllocNone);
        XSetWindowAttributes attributes{};
        attributes.colormap = groupHub.colormap;
        attributes.background_pixel = 0;
        attributes.border_pixel = 0;
        const Window hub = XCreateWindow(display, root, 0, 0, 1, 1, 0, region.depth, InputOutput, region.visual,
            CWColormap | CWBackPixel | CWBorderPixel, &attributes);
        if (!hub) return 0;
        XStoreName(display, hub, "naviamp-raster-hub");
        XClassHint* ownerClass = XAllocClassHint();
        if (ownerClass && XGetClassHint(display, owner, ownerClass)) {
            XSetClassHint(display, hub, ownerClass);
            if (ownerClass->res_name) XFree(ownerClass->res_name);
            if (ownerClass->res_class) XFree(ownerClass->res_class);
        }
        if (ownerClass) XFree(ownerClass);
        XWMHints hints{};
        hints.flags = InputHint | StateHint | WindowGroupHint;
        hints.input = False;
        hints.initial_state = NormalState;
        hints.window_group = groupHub.leader;
        XSetWMHints(display, hub, &hints);
        setAtoms(display, hub, "_NET_WM_WINDOW_TYPE", {"_NET_WM_WINDOW_TYPE_UTILITY"});
        setAtoms(display, hub, "_NET_WM_STATE", {"_NET_WM_STATE_SKIP_TASKBAR", "_NET_WM_STATE_SKIP_PAGER"});
        // Motif hints: decorations are given (flags bit 1) and are none.
        const unsigned long motif[5] = {2, 0, 0, 0, 0};
        const Atom motifAtom = XInternAtom(display, "_MOTIF_WM_HINTS", False);
        XChangeProperty(display, hub, motifAtom, motifAtom, 32, PropModeReplace,
            reinterpret_cast<const unsigned char*>(motif), 5);
        setTransientFor(display, hub, root);
        region.clearInput(hub);
        XMapWindow(display, hub);
        groupHub.hub = hub;
    }
    return groupHub.hub;
}

void restackGrouped(X11RasterRegion& region, Window ownerDrawable) {
    // The overlay may not be mapped yet: AWT requests the map asynchronously.
    const Window overlay = toplevelClient(region.display, region.parent);
    const Window owner = managedClient(region.display, ownerDrawable);
    if (!overlay || !owner || overlay == owner) return;
    const Window hub = ensureHub(region, owner);
    if (!hub) return;
    if (!TransientKeeper::instance().keep(region.display, overlay, hub)) setTransientFor(region.display, overlay, hub);
}

// Attachment modes Core selects; they match LinuxRasterAttachment.ordinal.
constexpr jint AttachOverrideRedirect = 0;
constexpr jint AttachGroupHub = 2;
}

// Keep raster windows immediately above their owner, rather than above unrelated applications
// or owned dialogs. Override-redirect windows have no WM frame and are restacked directly. The
// window manager stacks a managed overlay with its transient parent and ignores direct restacking:
// AWT names the owner, or, when Core asks for a group hub, restackGrouped names the hub.
extern "C" JNIEXPORT void JNICALL Java_app_naviamp_ui_LinuxRasterNative_restack(
    JNIEnv* env, jobject, jlong handle, jobject ownerComponent, jint attachment) {
    try {
        auto* region = reinterpret_cast<X11RasterRegion*>(handle);
        if (!region) return;
        const auto owner = parentFor(env, ownerComponent);
        if (!owner.display || !owner.drawable || owner.display != region->display) return;
        std::lock_guard lock(region->mutex);
        XLockDisplay(region->display);
        if (attachment != AttachOverrideRedirect) {
            if (attachment == AttachGroupHub) {
                restackGrouped(*region, owner.drawable);
                XFlush(region->display);
            }
            XUnlockDisplay(region->display);
            return;
        }
        Window sibling = owner.drawable;
        Window root = 0, parent = 0;
        for (;;) {
            Window* children = nullptr;
            unsigned int count = 0;
            const Status found = XQueryTree(region->display, sibling, &root, &parent, &children, &count);
            if (children) XFree(children);
            if (!found || !parent || parent == root) break;
            sibling = parent;
        }
        if (parent == root && sibling != region->parent) {
            XWindowChanges changes{};
            changes.sibling = sibling;
            changes.stack_mode = Above;
            XConfigureWindow(region->display, region->parent, CWSibling | CWStackMode, &changes);
            XFlush(region->display);
        }
        XUnlockDisplay(region->display);
    } catch (const std::exception& error) { report(env, error); }
}

extern "C" JNIEXPORT void JNICALL Java_app_naviamp_ui_LinuxRasterNative_close(
    JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<X11RasterRegion*>(handle);
}
