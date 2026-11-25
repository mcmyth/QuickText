package com.quicktext.system;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Build;
import android.os.SystemClock;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * System-server bridge bundled into the main QuickText APK.
 *
 * The class and package intentionally differ from earlier development module entries so LSPosed
 * cannot resolve a cached legacy implementation after the one-time reinstall.
 */
public final class SystemBridgeModule extends XposedModule {
    private static final String ACTION = "com.quicktext.LSPOSED_SYSTEM_FILL";
    private static final String PERMISSION = "com.quicktext.permission.SYSTEM_FILL";
    private static final String CLIPBOARD_ACTION = "com.quicktext.CLIPBOARD_CAPTURED";
    private static final String IME_VISIBILITY_ACTION = "com.quicktext.IME_VISIBILITY";
    private static final int IME_VISIBLE = 1 << 1;
    private static final int MAX_TEXT_LENGTH = 32_768;
    private static final int MAX_CLIPBOARD_TEXT_LENGTH = 100_000;
    private static Context systemContext;
    private static BroadcastReceiver systemReceiver;
    private static volatile ClassLoader systemServerLoader;
    private static volatile Object inputMethodManagerService;
    private static volatile Object currentInputConnection;
    private static volatile boolean inputHookInstalled;
    private static volatile boolean clipboardHookInstalled;
    private static boolean imeVisibilityHookInstalled;
    private static String lastClipboardText;
    private static long lastClipboardAt;

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        systemServerLoader = param.getClassLoader();
        installInputServiceHook(systemServerLoader);
        installClipboardHook(systemServerLoader);
        installImeVisibilityHook(systemServerLoader);
        startBridge(param.getClassLoader());
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        unregisterBridge();
        return true;
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        if (param.isSystemServer()) {
            android.os.Looper mainLooper = android.os.Looper.getMainLooper();
            if (mainLooper != null) {
                installImeVisibilityHook(mainLooper.getThread().getContextClassLoader());
            }
            ClassLoader loader = SystemBridgeModule.class.getClassLoader();
            startBridge(loader);
        }
    }

    private void installInputServiceHook(ClassLoader loader) {
        if (loader == null || inputHookInstalled) return;
        String className = Build.VERSION.SDK_INT >= 29
            ? "com.android.server.inputmethod.InputMethodManagerService"
            : "com.android.server.InputMethodManagerService";
        try {
            Class<?> serviceClass = Class.forName(className, false, loader);
            int hooked = 0;
            for (Constructor<?> constructor : serviceClass.getDeclaredConstructors()) {
                hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    inputMethodManagerService = chain.getThisObject();
                    android.util.Log.i("QuickTextSystemBridge", "InputMethodManagerService captured");
                    return result;
                });
                hooked++;
            }
            for (Method method : serviceClass.getDeclaredMethods()) {
                int connectionArg = inputConnectionArgument(method.getParameterTypes());
                if ("startInputUncheckedLocked".equals(method.getName()) && connectionArg >= 0) {
                    int argumentIndex = connectionArg;
                    hook(method).intercept(chain -> {
                        currentInputConnection = chain.getArg(argumentIndex);
                        return chain.proceed();
                    });
                    hooked++;
                }
                if (!"setImeWindowStatusLocked".equals(method.getName())) continue;
                hook(method).intercept(chain -> {
                    inputMethodManagerService = chain.getThisObject();
                    return chain.proceed();
                });
                hooked++;
            }
            inputHookInstalled = hooked > 0;
            android.util.Log.i(
                "QuickTextSystemBridge",
                "InputMethodManagerService hooks=" + hooked
            );
        } catch (Throwable failure) {
            android.util.Log.e("QuickTextSystemBridge", "Unable to hook input service", failure);
        }
    }

    private synchronized void installImeVisibilityHook(ClassLoader loader) {
        if (loader == null || imeVisibilityHookInstalled) return;
        try {
            Class<?> service = Class.forName(
                "com.android.server.statusbar.StatusBarManagerService", false, loader
            );
            for (Method method : service.getDeclaredMethods()) {
                if (!"setImeWindowStatus".equals(method.getName())) continue;
                Class<?>[] args = method.getParameterTypes();
                if (args.length < 4 || args[0] != int.class) continue;
                int visibilityIndex = args[1] == android.os.IBinder.class ? 2 : 1;
                if (args.length <= visibilityIndex + 2 || args[visibilityIndex] != int.class
                    || args[visibilityIndex + 1] != int.class || args[visibilityIndex + 2] != boolean.class) continue;
                hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    if ((Integer) chain.getArg(0) == android.view.Display.DEFAULT_DISPLAY) {
                        boolean visible = ((Integer) chain.getArg(visibilityIndex) & IME_VISIBLE) != 0;
                        publishImeVisibility(visible);
                    }
                    return result;
                });
                imeVisibilityHookInstalled = true;
            }
            android.util.Log.i("QuickTextSystemBridge", "Status bar IME observer=" + imeVisibilityHookInstalled);
        } catch (Throwable failure) {
            android.util.Log.w("QuickTextSystemBridge", "Status bar IME observer unavailable", failure);
        }
    }

    private static void publishImeVisibility(boolean visible) {
        Context context = systemContext;
        if (context == null) return;
        try {
            context.getMainExecutor().execute(() -> {
                if (systemContext != context) return;
                try {
                    context.sendBroadcast(new Intent(IME_VISIBILITY_ACTION)
                        .setPackage("com.quicktext")
                        .putExtra("visible", visible));
                } catch (RuntimeException failure) {
                    android.util.Log.w("QuickTextSystemBridge", "Could not report IME visibility", failure);
                }
            });
        } catch (RuntimeException failure) {
            android.util.Log.w("QuickTextSystemBridge", "Could not schedule IME visibility", failure);
        }
    }

    private static int inputConnectionArgument(Class<?>[] types) {
        for (int index = 0; index < types.length; index++) {
            String name = types[index].getName();
            if (name.endsWith("IInputContext")
                || name.endsWith("IRemoteInputConnection")) return index;
        }
        return -1;
    }

    private void installClipboardHook(ClassLoader loader) {
        if (loader == null || clipboardHookInstalled) return;
        String className = Build.VERSION.SDK_INT >= 29
            ? "com.android.server.clipboard.ClipboardService"
            : "com.android.server.ClipboardService";
        try {
            Class<?> serviceClass = Class.forName(className, false, loader);
            int hooked = 0;
            for (Method method : serviceClass.getDeclaredMethods()) {
                if (!method.getName().contains("setPrimaryClip")) continue;
                int clipArgument = clipDataArgument(method.getParameterTypes());
                if (clipArgument < 0) continue;
                int index = clipArgument;
                hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    android.util.Log.i(
                        "QuickTextSystemBridge",
                        "Clipboard write observed via " + method.getName()
                    );
                    publishClipboard((ClipData) chain.getArg(index));
                    return result;
                });
                hooked++;
            }
            clipboardHookInstalled = hooked > 0;
            android.util.Log.i(
                "QuickTextSystemBridge",
                "ClipboardService hooks=" + hooked
            );
        } catch (Throwable failure) {
            android.util.Log.e("QuickTextSystemBridge", "Unable to hook clipboard service", failure);
        }
    }

    private static int clipDataArgument(Class<?>[] types) {
        for (int index = 0; index < types.length; index++) {
            if (ClipData.class.isAssignableFrom(types[index])) return index;
        }
        return -1;
    }

    private static void publishClipboard(ClipData clip) {
        Context context = systemContext;
        if (context == null || clip == null || clip.getItemCount() == 0) {
            android.util.Log.w("QuickTextSystemBridge", "Clipboard publish skipped");
            return;
        }
        String label = clip.getDescription().getLabel() == null
            ? ""
            : clip.getDescription().getLabel().toString();
        if (label.startsWith("QuickText")) {
            android.util.Log.i("QuickTextSystemBridge", "QuickText clipboard skipped");
            return;
        }
        if (clip.getDescription().getExtras() != null
            && clip.getDescription().getExtras().getBoolean(
                "android.content.extra.IS_SENSITIVE", false)) return;

        String text = null;
        for (int index = 0; index < clip.getItemCount(); index++) {
            CharSequence value = clip.getItemAt(index).getText();
            if (value != null && value.length() > 0) {
                text = value.toString();
                break;
            }
        }
        if (text == null || text.isEmpty() || text.length() > MAX_CLIPBOARD_TEXT_LENGTH) {
            android.util.Log.w("QuickTextSystemBridge", "Clipboard text rejected");
            return;
        }
        android.util.Log.i(
            "QuickTextSystemBridge",
            "Clipboard text published length=" + text.length()
        );
        synchronized (SystemBridgeModule.class) {
            long now = SystemClock.elapsedRealtime();
            if (text.equals(lastClipboardText) && now - lastClipboardAt < 2_000) return;
            lastClipboardText = text;
            lastClipboardAt = now;
        }
        long identity = Binder.clearCallingIdentity();
        try {
            context.sendOrderedBroadcast(
                new Intent(CLIPBOARD_ACTION)
                    .setPackage("com.quicktext")
                    .putExtra("text", text)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                null
            );
        } catch (Throwable failure) {
            android.util.Log.w("QuickTextSystemBridge", "Unable to publish clipboard", failure);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void startBridge(ClassLoader loader) {
        if (loader == null) return;
        Thread thread = new Thread(() -> {
            for (int attempt = 0; attempt < 600; attempt++) {
                Context context = systemContext(loader);
                if (context != null) {
                    ClassLoader serverLoader = systemServerLoader;
                    if (serverLoader != null) {
                        installInputServiceHook(serverLoader);
                        installClipboardHook(serverLoader);
                    }
                    if (registerBridge(context)) return;
                }
                SystemClock.sleep(200);
            }
            android.util.Log.e("QuickTextSystemBridge", "Timed out waiting for system context");
        }, "QuickTextSystemBridgeInit");
        thread.setDaemon(true);
        thread.start();
    }

    private static Context systemContext(ClassLoader loader) {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread", false, loader);
            Method current = activityThread.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object thread = current.invoke(null);
            if (thread == null) return null;
            ClassLoader serverLoader = thread.getClass().getClassLoader();
            if (serverLoader != null) systemServerLoader = serverLoader;
            Method getSystemContext = activityThread.getDeclaredMethod("getSystemContext");
            getSystemContext.setAccessible(true);
            Object context = getSystemContext.invoke(thread);
            return context instanceof Context ? (Context) context : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean registerBridge(Context context) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context source, Intent intent) {
                if (!ACTION.equals(intent.getAction())
                    || SystemClock.elapsedRealtime() > intent.getLongExtra("expires", 0)) return;
                // Status checks acknowledge receiver availability without touching input.
                if (intent.getBooleanExtra("status_only", false)) {
                    if (isOrderedBroadcast()) {
                        setResultCode(Activity.RESULT_OK);
                        setResultData("ok");
                    }
                    return;
                }
                PendingResult pending = goAsync();
                new Thread(() -> {
                    int code = Activity.RESULT_CANCELED;
                    String result = null;
                    try {
                        String text = intent.getStringExtra("text");
                        boolean succeeded = intent.getBooleanExtra("back", false)
                            ? sendBack()
                            : text != null && !text.isEmpty() && text.length() <= MAX_TEXT_LENGTH
                                && commitCurrentText(text);
                        if (succeeded) {
                            code = Activity.RESULT_OK;
                            result = "ok";
                        }
                    } catch (Throwable failure) {
                        android.util.Log.e("QuickTextSystemBridge", "System input action failed", failure);
                    } finally {
                        pending.setResultCode(code);
                        pending.setResultData(result);
                        pending.finish();
                    }
                }, "QuickTextSystemPaste").start();
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(
                    receiver,
                    new IntentFilter(ACTION),
                    PERMISSION,
                    null,
                    Context.RECEIVER_EXPORTED
                );
            } else {
                context.registerReceiver(receiver, new IntentFilter(ACTION), PERMISSION, null);
            }
            systemContext = context;
            systemReceiver = receiver;
            android.util.Log.i("QuickTextSystemBridge", "Single-APK system bridge ready");
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }

    private static void unregisterBridge() {
        Context context = systemContext;
        BroadcastReceiver receiver = systemReceiver;
        systemContext = null;
        systemReceiver = null;
        inputMethodManagerService = null;
        if (context == null || receiver == null) return;
        try {
            context.unregisterReceiver(receiver);
        } catch (Throwable ignored) {
            // System server may already be shutting down.
        }
    }

    // Called only by the signature-protected bridge after the panel window is removed.
    private static boolean sendBack() throws ReflectiveOperationException {
        Context context = systemContext;
        if (context == null) return false;
        Object manager = context.getSystemService(Context.INPUT_SERVICE);
        if (manager == null) return false;
        Method inject = manager.getClass().getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
        long now = SystemClock.uptimeMillis();
        android.view.KeyEvent down = new android.view.KeyEvent(now, now,
            android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK, 0, 0,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            android.view.KeyEvent.FLAG_FROM_SYSTEM, android.view.InputDevice.SOURCE_KEYBOARD);
        // WAIT_FOR_FINISH keeps down/up ordered; never retry a partially delivered Back.
        if (!Boolean.TRUE.equals(inject.invoke(manager, down, 2))) return false;
        android.view.KeyEvent up = android.view.KeyEvent.changeAction(down, android.view.KeyEvent.ACTION_UP);
        return Boolean.TRUE.equals(inject.invoke(manager, up, 2));
    }

    private static boolean commitCurrentText(String text) {
        try {
            Object inputContext = currentInputConnection;
            Object service = inputMethodManagerService;
            if (inputContext == null && service != null) {
                try {
                    inputContext = getField(service.getClass(), "mCurInputContext", service);
                } catch (NoSuchFieldException ignored) {
                    // Android 17 moved the connection into UserData.
                }
            }
            if (inputContext == null) {
                android.util.Log.w("QuickTextSystemBridge", "Current input connection is null");
                return false;
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Object header = commandHeader(inputContext.getClass().getClassLoader());
                invokeNamed(inputContext, "finishComposingText", 1, header);
                return invokeCommit(inputContext, 3, header, text, 1);
            }
            invokeNamed(inputContext, "finishComposingText", 0);
            return invokeCommit(inputContext, 2, text, 1);
        } catch (Throwable failure) {
            android.util.Log.e("QuickTextSystemBridge", "commitText failed", failure);
            return false;
        }
    }

    private static Object getField(Class<?> type, String name, Object target) throws Exception {
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object commandHeader(ClassLoader loader) throws Exception {
        Class<?> type = Class.forName(
            "com.android.internal.inputmethod.InputConnectionCommandHeader",
            true,
            loader
        );
        Constructor<?> constructor = type.getDeclaredConstructor(int.class);
        constructor.setAccessible(true);
        return constructor.newInstance(0);
    }

    private static Object invokeNamed(
        Object target,
        String name,
        int parameterCount,
        Object... arguments
    ) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            if (!name.equals(method.getName()) || method.getParameterCount() != parameterCount) continue;
            method.setAccessible(true);
            return method.invoke(target, arguments);
        }
        throw new NoSuchMethodException(
            target.getClass().getName() + "." + name + "/" + parameterCount
        );
    }

    private static boolean invokeCommit(
        Object target,
        int parameterCount,
        Object... arguments
    ) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            if (!"commitText".equals(method.getName())
                || method.getParameterCount() != parameterCount) continue;
            method.setAccessible(true);
            Object result = method.invoke(target, arguments);
            return method.getReturnType() == void.class || Boolean.TRUE.equals(result);
        }
        throw new NoSuchMethodException(
            target.getClass().getName() + ".commitText/" + parameterCount
        );
    }
}
