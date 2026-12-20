package com.ftpmgr

import com.sun.jna.Callback
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Windows 原生系统托盘（Unicode）。
 * 用 Windows API 直接建托盘图标和右键菜单，绕开 AWT PopupMenu 在中文系统下的菜单乱码。
 */
object NativeTray {
    private const val WM_TRAYICON = 0x0800
    private const val WM_RBUTTONUP = 0x0205
    private const val WM_LBUTTONDBLCLK = 0x0203
    private const val WM_COMMAND = 0x0111
    private const val WM_DESTROY = 0x0002
    private const val IDM_SHOW = 1001
    private const val IDM_EXIT = 1002
    private const val NIM_ADD = 0
    private const val NIM_MODIFY = 1
    private const val NIM_DELETE = 2
    private const val NIF_MESSAGE = 0x01
    private const val NIF_ICON = 0x02
    private const val NIF_TIP = 0x04
    private const val TPM_RIGHTBUTTON = 0x0002
    private const val MF_STRING = 0x0000
    private const val MF_SEPARATOR = 0x0800
    private const val IDI_APPLICATION = 32512
    private const val IMAGE_ICON = 1
    private const val LR_LOADFROMFILE = 0x0008

    /** 从内嵌 ico 资源加载自定义托盘图标；多重兜底，保证不出现空白图标 */
    private fun loadIcon(): Pointer {
        try {
            val stream = NativeTray::class.java.getResourceAsStream("/app-icon.ico") ?: return fallbackIcon()
            val tmp = java.io.File.createTempFile("ftp-tray-icon", ".ico")
            tmp.deleteOnExit()
            stream.use { inp -> java.io.FileOutputStream(tmp).use { out -> inp.copyTo(out) } }
            // 首选：ExtractIconEx 专门从 .ico 文件提取图标，最可靠
            val small = PointerByReference()
            val big = PointerByReference()
            val n = s32.ExtractIconExW(WString(tmp.absolutePath), 0, big, small, 1)
            if (n > 0) {
                val h = small.value ?: big.value
                if (h != null) return h
            }
            // 备选：LoadImageW 指定 32x32（ico 内含该尺寸）
            val h2 = u32.LoadImageW(null, WString(tmp.absolutePath), IMAGE_ICON, 32, 32, LR_LOADFROMFILE)
            if (h2 != null) return h2
        } catch (_: Exception) {}
        return fallbackIcon()
    }


    private fun fallbackIcon(): Pointer = u32.LoadIconW(null, Pointer(IDI_APPLICATION.toLong()))

    private interface U32 : StdCallLibrary {
        fun RegisterClassW(wc: WNDCLASS): Short
        fun CreateWindowExW(dwExStyle: Int, lpClassName: WString, lpWindowName: WString,
            dwStyle: Int, x: Int, y: Int, w: Int, h: Int, hWndParent: Pointer?,
            hMenu: Pointer?, hInstance: Pointer?, lpParam: Pointer?): Pointer
        fun DefWindowProcW(hWnd: Pointer, msg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
        fun LoadIconW(hInstance: Pointer?, lpIconName: Pointer): Pointer
        fun LoadImageW(hInstance: Pointer?, lpszName: WString?, uType: Int, cx: Int, cy: Int, fuLoad: Int): Pointer?
        fun DestroyIcon(hIcon: Pointer): Boolean
        fun CreatePopupMenu(): Pointer
        fun AppendMenuW(hMenu: Pointer, uFlags: Int, uIDNewItem: Pointer?, lpNewItem: WString?): Boolean
        fun TrackPopupMenu(hMenu: Pointer, uFlags: Int, x: Int, y: Int, nReserved: Int,
            hWnd: Pointer, prcRect: Pointer?): Int
        fun DestroyMenu(hMenu: Pointer): Boolean
        fun GetCursorPos(lpPoint: POINT): Boolean
        fun SetForegroundWindow(hWnd: Pointer): Boolean
        fun GetMessageW(lpMsg: MSG, hWnd: Pointer?, wMsgFilterMin: Int, wMsgFilterMax: Int): Int
        fun TranslateMessage(lpMsg: MSG): Boolean
        fun DispatchMessageW(lpMsg: MSG)
    }

    private interface S32 : StdCallLibrary {
        fun Shell_NotifyIconW(dwMessage: Int, lpdata: NOTIFYICONDATAW): Boolean
        fun ExtractIconExW(lpszFile: WString, nIconIndex: Int, phiconLarge: PointerByReference?,
            phiconSmall: PointerByReference?, nIcons: Int): Int
    }

    private interface K32 : StdCallLibrary {
        fun GetModuleHandleW(lpModuleName: WString?): Pointer?
    }

    private interface WndProc : Callback {
        fun callback(hWnd: Pointer, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer?
    }

    @Structure.FieldOrder("style", "lpfnWndProc", "cbClsExtra", "cbWndExtra", "hInstance",
        "hIcon", "hCursor", "hbrBackground", "lpszMenuName", "lpszClassName")
    class WNDCLASS : Structure() {
        @JvmField var style: Int = 0
        @JvmField var lpfnWndProc: Callback? = null
        @JvmField var cbClsExtra: Int = 0
        @JvmField var cbWndExtra: Int = 0
        @JvmField var hInstance: Pointer? = null
        @JvmField var hIcon: Pointer? = null
        @JvmField var hCursor: Pointer? = null
        @JvmField var hbrBackground: Pointer? = null
        @JvmField var lpszMenuName: WString? = null
        @JvmField var lpszClassName: WString? = null
    }

    @Structure.FieldOrder("x", "y")
    class POINT : Structure() {
        @JvmField var x: Int = 0
        @JvmField var y: Int = 0
    }

    @Structure.FieldOrder("hwnd", "message", "wParam", "lParam", "time", "pt")
    class MSG : Structure() {
        @JvmField var hwnd: Pointer? = null
        @JvmField var message: Int = 0
        @JvmField var wParam: Pointer? = null
        @JvmField var lParam: Pointer? = null
        @JvmField var time: Int = 0
        @JvmField var pt: POINT = POINT()
    }

    @Structure.FieldOrder("Data1", "Data2", "Data3", "Data4")
    class GUID : Structure() {
        @JvmField var Data1: Int = 0
        @JvmField var Data2: Short = 0
        @JvmField var Data3: Short = 0
        @JvmField var Data4: ByteArray = ByteArray(8)
    }

    @Structure.FieldOrder("cbSize", "hWnd", "uID", "uFlags", "uCallbackMessage", "hIcon", "szTip",
        "dwState", "dwStateMask", "szInfo", "uTimeoutOrVersion", "szInfoTitle", "dwInfoFlags",
        "guidItem", "hBalloonIcon")
    class NOTIFYICONDATAW : Structure() {
        @JvmField var cbSize: Int = 0
        @JvmField var hWnd: Pointer? = null
        @JvmField var uID: Int = 0
        @JvmField var uFlags: Int = 0
        @JvmField var uCallbackMessage: Int = 0
        @JvmField var hIcon: Pointer? = null
        @JvmField var szTip: CharArray = CharArray(128)
        @JvmField var dwState: Int = 0
        @JvmField var dwStateMask: Int = 0
        @JvmField var szInfo: CharArray = CharArray(256)
        @JvmField var uTimeoutOrVersion: Int = 0
        @JvmField var szInfoTitle: CharArray = CharArray(64)
        @JvmField var dwInfoFlags: Int = 0
        @JvmField var guidItem: GUID? = null
        @JvmField var hBalloonIcon: Pointer? = null

        init { allocateMemory() }
        fun structSize(): Int = size()
    }

    private val u32: U32 by lazy { Native.load("user32", U32::class.java) }
    private val s32: S32 by lazy { Native.load("shell32", S32::class.java) }
    private val k32: K32 by lazy { Native.load("kernel32", K32::class.java) }

    private val installed = AtomicBoolean(false)
    @Volatile private var iconReady = false
    @Volatile private var hwnd: Pointer? = null
    @Volatile private var showCallback: () -> Unit = {}
    @Volatile private var exitCallback: () -> Unit = {}
    @Volatile private var tooltipText = "FTP 管理器"
    private var wndProcRef: WndProc? = null

    val supported: Boolean get() = true
    val isInstalled: Boolean get() = iconReady
    var lastError: String = ""

    private fun ptrInt(p: Pointer?): Int = if (p == null) 0 else Pointer.nativeValue(p).toInt()

    /** 窗口过程：右键菜单 / 双击恢复 / 菜单命令 */
    private val wndProc = object : WndProc {
        override fun callback(hWnd: Pointer, uMsg: Int, wParam: Pointer?, lParam: Pointer?): Pointer? {
            when (uMsg) {
                WM_TRAYICON -> when (ptrInt(lParam)) {
                    WM_RBUTTONUP -> {
                        val menu = u32.CreatePopupMenu()
                        u32.AppendMenuW(menu, MF_STRING, Pointer(IDM_SHOW.toLong()), WString("显示窗口"))
                        u32.AppendMenuW(menu, MF_SEPARATOR, null, null)
                        u32.AppendMenuW(menu, MF_STRING, Pointer(IDM_EXIT.toLong()), WString("退出"))
                        val pt = POINT()
                        u32.GetCursorPos(pt)
                        u32.SetForegroundWindow(hWnd)
                        u32.TrackPopupMenu(menu, TPM_RIGHTBUTTON, pt.x, pt.y, 0, hWnd, null)
                        u32.DestroyMenu(menu)
                    }
                    WM_LBUTTONDBLCLK -> showCallback()
                }
                WM_COMMAND -> when (ptrInt(wParam)) {
                    IDM_SHOW -> showCallback()
                    IDM_EXIT -> { remove(); exitCallback() }
                }
                WM_DESTROY -> return null
            }
            return u32.DefWindowProcW(hWnd, uMsg, wParam, lParam)
        }
    }

    fun install(onShow: () -> Unit, onExit: () -> Unit) {
        if (!installed.compareAndSet(false, true)) return
        showCallback = onShow
        exitCallback = onExit
        wndProcRef = wndProc
        Thread({
            try {
                val hInst = k32.GetModuleHandleW(null)
                val wc = WNDCLASS()
                wc.lpfnWndProc = wndProc
                wc.hInstance = hInst
                wc.lpszClassName = WString("FTPManagerTrayClass")
                val rc = u32.RegisterClassW(wc)
                val h = u32.CreateWindowExW(0, WString("FTPManagerTrayClass"), WString("FTPTray"),
                    0, 0, 0, 0, 0, Pointer(-3), null, hInst, null) // HWND_MESSAGE = -3
                if (h == null) throw RuntimeException("CreateWindowExW 返回 null")
                hwnd = h
                val nid = NOTIFYICONDATAW()
                nid.cbSize = nid.structSize()
                nid.hWnd = h
                nid.uID = 1
                nid.uFlags = NIF_MESSAGE or NIF_ICON or NIF_TIP
                nid.uCallbackMessage = WM_TRAYICON
                nid.hIcon = loadIcon()
                tooltipText.toCharArray().copyInto(nid.szTip)
                val added = s32.Shell_NotifyIconW(NIM_ADD, nid)
                iconReady = added
                lastError = if (added) "" else "Shell_NotifyIcon 返回 false"
                val msg = MSG()
                while (u32.GetMessageW(msg, null, 0, 0) > 0) {
                    u32.TranslateMessage(msg)
                    u32.DispatchMessageW(msg)
                }
            } catch (e: Throwable) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                installed.set(false)
            }
        }, "native-tray").apply { isDaemon = true; start() }
    }


    fun updateTooltip(text: String) {
        tooltipText = text
        val h = hwnd ?: return
        try {
            val nid = NOTIFYICONDATAW()
            nid.cbSize = nid.structSize()
            nid.hWnd = h
            nid.uID = 1
            nid.uFlags = NIF_TIP
            text.take(127).toCharArray().copyInto(nid.szTip)
            s32.Shell_NotifyIconW(NIM_MODIFY, nid)
        } catch (_: Exception) {}
    }

    fun remove() {
        val h = hwnd ?: return
        try {
            val nid = NOTIFYICONDATAW()
            nid.cbSize = nid.structSize()
            nid.hWnd = h
            nid.uID = 1
            s32.Shell_NotifyIconW(NIM_DELETE, nid)
        } catch (_: Exception) {}
        hwnd = null
        iconReady = false
    }
}

