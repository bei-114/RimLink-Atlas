package rimlink;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/** Strict, bounded mailbox codec shared by game code and standalone tests. */
public final class Protocol {
    public static final int MAX_BYTES = 16 * 1024;
    public record Request(String id, String channel, String item, int count) {}
    public record Ack(String id, String channel, String status, int count, String message) {}
    private Protocol() {}
    public static String channel(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{8,64}")) throw new IllegalArgumentException("Invalid channel (8..64 ASCII letters, digits, - or _)");
        return value;
    }
    public static String id(String value) {
        if (value == null || !value.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("Invalid UUID id");
        return value;
    }
    public static String item(String value) {
        if (!Set.of("wood", "iron", "food").contains(value) && !Goods.ITEMS.containsKey(value)) throw new IllegalArgumentException("Supported items: wood, iron, food + "+Goods.ITEMS.keySet());
        return value;
    }
    public static int count(String value) {
        if (!value.matches("[0-9]{1,3}")) throw new IllegalArgumentException("Invalid count");
        int n = Integer.parseInt(value);
        if (n < 1 || n > 256) throw new IllegalArgumentException("Count must be 1..256");
        return n;
    }
    public static byte[] read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) throw new IOException("Invalid or oversized file");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("File exceeds 16 KiB");
            return bytes;
        }
    }
    private static Map<String,String> parse(byte[] bytes, String rootName, Set<String> fields) throws Exception {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("Invalid XML size");
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        var builder = f.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
            @Override public void error(org.xml.sax.SAXParseException e) throws org.xml.sax.SAXException { throw e; }
            @Override public void fatalError(org.xml.sax.SAXParseException e) throws org.xml.sax.SAXException { throw e; }
        });
        Element root = builder.parse(new ByteArrayInputStream(bytes)).getDocumentElement();
        if (!rootName.equals(root.getTagName()) || root.getAttributes().getLength() != 1 || !"1".equals(root.getAttribute("version"))) throw new IllegalArgumentException("Invalid root or version");
        Map<String,String> result = new HashMap<>();
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.TEXT_NODE && node.getTextContent().isBlank()) continue;
            if (!(node instanceof Element e) || !fields.contains(e.getTagName()) || e.hasAttributes()) throw new IllegalArgumentException("Unexpected XML field");
            for (Node child = e.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child.getNodeType() != Node.TEXT_NODE) throw new IllegalArgumentException("Fields must contain plain text");
            }
            if (result.put(e.getTagName(), e.getTextContent()) != null) throw new IllegalArgumentException("Duplicate XML field");
        }
        if (!result.keySet().equals(fields)) throw new IllegalArgumentException("Missing XML field");
        return result;
    }
    public static Request request(byte[] bytes, String expectedChannel, String expectedId) throws Exception {
        var p = parse(bytes, "RimLinkRequest", Set.of("id", "channel", "item", "count"));
        String id = id(p.get("id")), ch = channel(p.get("channel"));
        if (!id.equals(expectedId) || !ch.equals(expectedChannel)) throw new IllegalArgumentException("Request identity mismatch");
        return new Request(id, ch, item(p.get("item")), count(p.get("count")));
    }
    public static Ack ack(byte[] bytes, Request request) throws Exception {
        var p = parse(bytes, "RimLinkAck", Set.of("id", "channel", "status", "count", "message"));
        String id = id(p.get("id")), ch = channel(p.get("channel")), status = p.get("status"), message = p.get("message");
        if (!id.equals(request.id()) || !ch.equals(request.channel())) throw new IllegalArgumentException("Ack identity mismatch");
        if (!Set.of("accepted", "rejected").contains(status)) throw new IllegalArgumentException("Invalid ack status");
        int count;
        if(status.equals("accepted")) {
            count=count(p.get("count"));
            if(count!=request.count()) throw new IllegalArgumentException("Accepted count mismatch");
        } else {
            if(!"0".equals(p.get("count"))) throw new IllegalArgumentException("Rejected count must be zero");
            count=0;
        }
        if (message.codePointCount(0, message.length()) > 200 || message.codePoints().anyMatch(c -> Character.isISOControl(c))) throw new IllegalArgumentException("Invalid ack message");
        return new Ack(id, ch, status, count, message);
    }
    private static String ackMessage(String message) {
        if (message.codePointCount(0, message.length()) > 200 || message.codePoints().anyMatch(c -> Character.isISOControl(c)) || message.chars().anyMatch(c -> "<>&".indexOf(c) >= 0)) throw new IllegalArgumentException("Invalid ack message");
        return message;
    }
    /** Encodes an acknowledgement this side authored. The XML stays parseable by Protocol.ack. */
    public static byte[] encode(Ack a) {
        id(a.id()); channel(a.channel());
        if (!Set.of("accepted", "rejected").contains(a.status())) throw new IllegalArgumentException("Invalid ack status");
        int count;
        if (a.status().equals("accepted")) { count = count(Integer.toString(a.count())); if (count <= 0) throw new IllegalArgumentException("Accepted count must be positive"); }
        else { if (a.count() != 0) throw new IllegalArgumentException("Rejected count must be zero"); count = 0; }
        String message = ackMessage(a.message() == null ? "" : a.message());
        return ("<RimLinkAck version=\"1\"><id>" + a.id() + "</id><channel>" + a.channel() + "</channel><status>" + a.status() + "</status><count>" + count + "</count><message>" + message + "</message></RimLinkAck>\n").getBytes(StandardCharsets.UTF_8);
    }
    /** Parses an acknowledgement without a local request copy; used only for journal recovery from an existing receipt. */
    public static Ack ackLoose(byte[] bytes) throws Exception {
        var p = parse(bytes, "RimLinkAck", Set.of("id", "channel", "status", "count", "message"));
        String status = p.get("status");
        if (!Set.of("accepted", "rejected").contains(status)) throw new IllegalArgumentException("Invalid ack status");
        int count;
        if (status.equals("accepted")) count = count(p.get("count"));
        else { if (!"0".equals(p.get("count"))) throw new IllegalArgumentException("Rejected count must be zero"); count = 0; }
        String message = p.get("message");
        if (message.codePointCount(0, message.length()) > 200 || message.codePoints().anyMatch(c -> Character.isISOControl(c))) throw new IllegalArgumentException("Invalid ack message");
        return new Ack(id(p.get("id")), channel(p.get("channel")), status, count, message);
    }
    public static byte[] encode(Request r) {
        id(r.id()); channel(r.channel()); item(r.item()); count(Integer.toString(r.count()));
        return ("<RimLinkRequest version=\"1\"><id>" + r.id() + "</id><channel>" + r.channel() + "</channel><item>" + r.item() + "</item><count>" + r.count() + "</count></RimLinkRequest>\n").getBytes(StandardCharsets.UTF_8);
    }
    /** Unique final names and a CREATE_NEW lock prevent cooperating writers overwriting a final file. */
    public static void atomicNew(Path target, byte[] bytes) throws IOException {
        try (Staged staged = stage(target, bytes)) { staged.publish(); }
    }
    public static Staged stage(Path target, byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) throw new IOException("File exceeds 16 KiB");
        Files.createDirectories(target.getParent());
        Path lock = target.resolveSibling(target.getFileName() + ".lock");
        Path tmp = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        // Acquire before entering cleanup, so a failed acquisition never removes another writer's lock.
        var handle = Files.newByteChannel(lock, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
            try (var out = java.nio.channels.FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                var buffer = java.nio.ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) out.write(buffer);
                out.force(true);
            }
            return new Staged(target, tmp, lock, handle);
        } catch (IOException e) { handle.close(); Files.deleteIfExists(tmp); Files.deleteIfExists(lock); throw e; }
    }
    public static final class Staged implements AutoCloseable {
        private final Path target, tmp, lock;
        private final java.nio.channels.SeekableByteChannel handle;
        private Staged(Path target, Path tmp, Path lock, java.nio.channels.SeekableByteChannel handle) { this.target=target; this.tmp=tmp; this.lock=lock; this.handle=handle; }
        public void publish() throws IOException {
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        }
        @Override public void close() throws IOException { try { handle.close(); Files.deleteIfExists(tmp); } finally { Files.deleteIfExists(lock); } }
    }
    public static Path root() {
        Path session = AtlasLaunch.mailbox();
        if (session != null) return session;
        String custom = System.getenv("MINECRAFT_RIMLINK_DIR");
        Path root = custom == null || custom.isBlank() ? Path.of(Objects.requireNonNull(System.getenv("LOCALAPPDATA"), "LOCALAPPDATA"), "MinecraftRimLink") : Path.of(custom);
        if (!root.isAbsolute()) throw new IllegalArgumentException("MINECRAFT_RIMLINK_DIR must be absolute");
        return root.normalize();
    }
    public static Path directory(Path root, String ch, String kind) {
        channel(ch);
        if (!Set.of("requests", "acks", "rw-requests", "rw-acks", "mc-receiver-state").contains(kind)) throw new IllegalArgumentException("Invalid directory");
        return root.resolve("channels").resolve(ch).resolve(kind);
    }
    public static Path file(Path root, String ch, String kind, String id) {
        id(id);
        return directory(root, ch, kind).resolve(id + ".xml");
    }
}
