import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.dnd.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.accessibility.*;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

/**
 * Presses buttons in the installed Glaud from the inside, so that it can be tried without taking over anyone's mouse. It
 * is not part of the app. How to start it is in docs/DEVELOPING.md, under "Trying the installed app without a person".
 *
 * It reads the file "commands" in Glaud's folder, one per line, and writes what happened to "driver.log" next to it:
 *
 *   says           everything that a screen reader finds in the window
 *   click <text>   on the first thing with this text in it. Scrolls down to it if it has to
 *   last <text>    on the last one, such as in the recording next to the list
 *   type <text>    into the field that has the focus
 *   key V          together with Cmd on a Mac, and Ctrl elsewhere
 *   drop <folder>  all files in it, as if someone had dragged them onto the window. Without a folder, what is on the clipboard
 *   nobrowser      from now on, only note which page would have been opened
 *   close          the window, as its red button does. An empty file called .show in Glaud's folder opens it again
 *   tray           what the icon in the menu bar or the tray says, also while the window is closed
 *   menu <text>    chooses the item with this text in the menu of that icon. Without a text, it lists them
 *   icon <file>    saves what that icon looks like as a PNG
 */
public class Driver {
    private static PrintStream log;

    public static void premain(String folder, Instrumentation java) throws Exception {
        java.redefineModule(Desktop.class.getModule(), Set.of(), Map.of(), Map.of("java.awt", Set.of(Driver.class.getModule())), Set.of(), Map.of());
        log = new PrintStream(new FileOutputStream(folder + "/driver.log"), true, "UTF-8");
        System.setOut(log); // with -Dglaud.keepNotifications=1, this is where its notifications go
        Thread thread = new Thread(() -> follow(Path.of(folder, "commands")), "driver");
        thread.setDaemon(true);
        thread.start();
    }

    private static void follow(Path commands) {
        for (int done = 0; ; pause()) {
            try {
                List<String> lines = Files.exists(commands) ? Files.readAllLines(commands) : List.of();
                while (done < lines.size()) {
                    String line = lines.get(done++);
                    log.println("> " + line);
                    act(line.split(" ", 2)[0], line.contains(" ") ? line.split(" ", 2)[1] : "");
                }
            } catch (Throwable e) {
                log.println("failed: " + e);
            }
        }
    }

    private static void pause() {
        try { Thread.sleep(100); } catch (InterruptedException e) { throw new RuntimeException(e); }
    }

    private static void act(String command, String text) throws Exception {
        if (Set.of("tray", "menu", "icon").contains(command)) {
            icon(command, text, SystemTray.getSystemTray().getTrayIcons()[0]);
            log.println("done");
            return;
        }
        List<Component> all = new ArrayList<>();
        for (Window window : Window.getWindows()) if (window.isShowing() && window instanceof Frame && window.getWidth() > 300) collect(window, all);
        if (all.isEmpty()) throw new IllegalStateException("There is no window");
        switch (command) {
            case "says" -> {
                Set<String> names = new LinkedHashSet<>();
                onScreen(all, found -> names.add(found.getAccessibleName()));
                names.forEach(name -> log.println("  " + name.replace("\n", " ")));
            }
            case "click", "last" -> {
                Component window = first(all, c -> c.getMouseListeners().length > 0), wheel = first(all, c -> c.getMouseWheelListeners().length > 0);
                Point at = place(all, command, text);
                for (int i = 0; i < 100 && at == null; i++) {
                    SwingUtilities.invokeAndWait(() -> {
                        MouseWheelEvent down = new MouseWheelEvent(wheel, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), 0, window.getWidth() * 3 / 4, window.getHeight() / 2, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 3);
                        for (MouseWheelListener listener : wheel.getMouseWheelListeners()) listener.mouseWheelMoved(down);
                    });
                    pause();
                    if (place(all, command, text) == null) continue;
                    for (int still = 0; still < 5; still++) pause();
                    at = place(all, command, text);
                }
                if (at == null) throw new IllegalStateException("Out of sight: " + text);
                click(window, at);
            }
            case "type" -> {
                Component into = first(all, c -> c.getKeyListeners().length > 0);
                for (char letter : text.toCharArray()) SwingUtilities.invokeAndWait(() -> {
                    KeyEvent event = new KeyEvent(into, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, letter);
                    for (KeyListener listener : into.getKeyListeners()) listener.keyTyped(event);
                });
            }
            case "key" -> {
                Component into = first(all, c -> c.getKeyListeners().length > 0);
                int with = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
                for (int id : new int[] {KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED}) SwingUtilities.invokeAndWait(() -> {
                    KeyEvent event = new KeyEvent(into, id, System.currentTimeMillis(), with, KeyEvent.getExtendedKeyCodeForChar(text.charAt(0)), text.toLowerCase().charAt(0), KeyEvent.KEY_LOCATION_STANDARD);
                    for (KeyListener listener : into.getKeyListeners()) if (id == KeyEvent.KEY_PRESSED) listener.keyPressed(event); else listener.keyReleased(event);
                });
            }
            case "drop" -> drop(first(all, c -> c.getDropTarget() != null).getDropTarget(), text.isEmpty() ? Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null) : filesIn(text));
            case "nobrowser" -> {
                var peer = Desktop.class.getDeclaredField("peer");
                peer.setAccessible(true);
                peer.set(Desktop.getDesktop(), Proxy.newProxyInstance(null, new Class<?>[] {Class.forName("java.awt.peer.DesktopPeer")}, (self, method, given) -> {
                    if (method.getName().equals("isSupported")) return true;
                    log.println("  would open " + given[0]);
                    return null;
                }));
            }
            case "close" -> SwingUtilities.invokeAndWait(() -> all.get(0).dispatchEvent(new WindowEvent((Window) all.get(0), WindowEvent.WINDOW_CLOSING)));
            default -> throw new IllegalArgumentException("Unknown command");
        }
        log.println("done");
    }

    private static void icon(String command, String text, TrayIcon icon) throws Exception {
        PopupMenu menu = icon.getPopupMenu();
        switch (command) {
            case "tray" -> log.println("  " + icon.getToolTip());
            case "icon" -> {
                BufferedImage picture = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
                Graphics2D pen = picture.createGraphics();
                pen.drawImage(icon.getImage(), 0, 0, 128, 128, null);
                pen.dispose();
                ImageIO.write(picture, "png", new File(text));
            }
            case "menu" -> {
                boolean found = false;
                for (int i = 0; i < menu.getItemCount(); i++) {
                    MenuItem item = menu.getItem(i);
                    if (text.isEmpty()) log.println("  " + item.getLabel() + (item.isEnabled() ? "" : " (off)"));
                    if (text.isEmpty() || found || !item.isEnabled() || !item.getLabel().contains(text)) continue;
                    found = true;
                    ActionEvent event = new ActionEvent(item, ActionEvent.ACTION_PERFORMED, item.getActionCommand());
                    SwingUtilities.invokeAndWait(() -> { for (ActionListener listener : item.getActionListeners()) listener.actionPerformed(event); });
                }
                if (!found && !text.isEmpty()) throw new IllegalStateException("Nothing in the menu says " + text);
            }
        }
    }

    private static void collect(Component component, List<Component> into) {
        into.add(component);
        if (component instanceof Container container) for (Component inside : container.getComponents()) collect(inside, into);
    }

    private static Component first(List<Component> all, java.util.function.Predicate<Component> fits) {
        return all.stream().filter(fits).findFirst().orElseThrow();
    }

    /** The middle of it, or null if one would have to scroll to see it. */
    private static Point place(List<Component> all, String command, String text) throws Exception {
        List<Rectangle> places = new ArrayList<>();
        onScreen(all, found -> {
            if (found.getAccessibleName().contains(text) && found.getAccessibleComponent() != null) places.add(found.getAccessibleComponent().getBounds());
        });
        if (places.isEmpty()) throw new IllegalStateException("Nothing says " + text);
        places.removeIf(Rectangle::isEmpty);
        if (places.isEmpty()) return null;
        Rectangle place = places.get(command.equals("last") ? places.size() - 1 : 0);
        return new Point((int) place.getCenterX(), (int) place.getCenterY());
    }

    /** Goes through everything that has a name for screen readers. */
    private static void onScreen(List<Component> all, Consumer<AccessibleContext> visit) throws Exception {
        SwingUtilities.invokeAndWait(() -> { for (Component component : all) if (component instanceof Accessible accessible) walk(accessible.getAccessibleContext(), visit, 0); });
    }

    private static void walk(AccessibleContext context, Consumer<AccessibleContext> visit, int depth) {
        if (context == null || depth > 40) return;
        if (context.getAccessibleName() != null && !context.getAccessibleName().isBlank()) visit.accept(context);
        for (int i = 0; i < context.getAccessibleChildrenCount(); i++) {
            Accessible child = context.getAccessibleChild(i);
            if (child != null) walk(child.getAccessibleContext(), visit, depth + 1);
        }
    }

    private static void click(Component on, Point at) throws Exception {
        for (int id : new int[] {MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) SwingUtilities.invokeAndWait(() -> {
            boolean moved = id == MouseEvent.MOUSE_MOVED;
            int held = id == MouseEvent.MOUSE_PRESSED ? InputEvent.BUTTON1_DOWN_MASK : 0;
            MouseEvent event = new MouseEvent(on, id, System.currentTimeMillis(), held, at.x, at.y, moved ? 0 : 1, false, moved ? 0 : MouseEvent.BUTTON1);
            if (moved) for (MouseMotionListener listener : on.getMouseMotionListeners()) listener.mouseMoved(event);
            else for (MouseListener listener : on.getMouseListeners()) if (id == MouseEvent.MOUSE_PRESSED) listener.mousePressed(event); else listener.mouseReleased(event);
        });
    }

    private static Transferable filesIn(String folder) {
        List<File> files = Arrays.stream(Objects.requireNonNull(new File(folder).listFiles())).sorted().toList();
        return new Transferable() {
            @Override public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] {DataFlavor.javaFileListFlavor}; }
            @Override public boolean isDataFlavorSupported(DataFlavor flavor) { return flavor.equals(DataFlavor.javaFileListFlavor); }
            @Override public Object getTransferData(DataFlavor flavor) { return files; }
        };
    }

    private static void drop(DropTarget target, Transferable what) throws Exception {
        Point at = new Point(400, 300);
        int copy = DnDConstants.ACTION_COPY;
        SwingUtilities.invokeAndWait(() -> {
            DropTargetDragEvent drag = new DropTargetDragEvent(target.getDropTargetContext(), at, copy, copy) {
                @Override public Transferable getTransferable() { return what; }
                @Override public DataFlavor[] getCurrentDataFlavors() { return what.getTransferDataFlavors(); }
                @Override public void acceptDrag(int action) { }
                @Override public void rejectDrag() { log.println("  refused"); }
            };
            target.dragEnter(drag);
            target.dragOver(drag); // only now does the window look what is under it
            target.drop(new DropTargetDropEvent(target.getDropTargetContext(), at, copy, copy) {
                @Override public Transferable getTransferable() { return what; }
                @Override public DataFlavor[] getCurrentDataFlavors() { return what.getTransferDataFlavors(); }
                @Override public void acceptDrop(int action) { }
                @Override public void rejectDrop() { log.println("  refused"); }
                @Override public void dropComplete(boolean taken) { log.println(taken ? "  taken" : "  not taken"); }
            });
        });
    }
}
