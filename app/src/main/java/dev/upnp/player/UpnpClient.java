package dev.upnp.player;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

public final class UpnpClient {
    private static final String DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:";
    private static final int PAGE_SIZE = 200;
    private static final Logger LOG = Logger.getLogger(UpnpClient.class.getName());

    public static final class Server {
        public final String udn;
        public final String name;
        public final String controlUrl;
        public final String serviceType;

        public Server(String udn, String name, String controlUrl, String serviceType) {
            this.udn = Objects.requireNonNull(udn);
            this.name = Objects.requireNonNull(name);
            this.controlUrl = Objects.requireNonNull(controlUrl);
            this.serviceType = Objects.requireNonNull(serviceType);
        }
    }

    public static final class Item {
        public final String id;
        public final String parentId;
        public final String title;
        public final String url;
        public final boolean folder;

        public Item(String id, String parentId, String title, String url, boolean folder) {
            this.id = Objects.requireNonNull(id);
            this.parentId = Objects.requireNonNull(parentId);
            this.title = Objects.requireNonNull(title);
            this.url = Objects.requireNonNull(url);
            this.folder = folder;
        }
    }

    public static final Comparator<Item> NATURAL_ORDER = (left, right) -> {
        if (left.folder != right.folder) return left.folder ? -1 : 1;
        String a = left.title;
        String b = right.title;
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char ac = a.charAt(i);
            char bc = b.charAt(j);
            if (ac >= '0' && ac <= '9' && bc >= '0' && bc <= '9') {
                int ae = i;
                int be = j;
                while (ae < a.length() && a.charAt(ae) >= '0' && a.charAt(ae) <= '9') ae++;
                while (be < b.length() && b.charAt(be) >= '0' && b.charAt(be) <= '9') be++;
                int az = i;
                int bz = j;
                while (az < ae && a.charAt(az) == '0') az++;
                while (bz < be && b.charAt(bz) == '0') bz++;
                int comparison = Integer.compare(ae - az, be - bz);
                if (comparison != 0) return comparison;
                while (az < ae) {
                    comparison = Character.compare(a.charAt(az++), b.charAt(bz++));
                    if (comparison != 0) return comparison;
                }
                i = ae;
                j = be;
            } else {
                int comparison = Character.compare(Character.toLowerCase(ac), Character.toLowerCase(bc));
                if (comparison != 0) return comparison;
                i++;
                j++;
            }
        }
        int comparison = Integer.compare(a.length() - i, b.length() - j);
        if (comparison == 0) comparison = a.compareToIgnoreCase(b);
        if (comparison == 0) comparison = a.compareTo(b);
        if (comparison == 0) comparison = left.id.compareTo(right.id);
        return comparison;
    };

    public List<Server> discover() throws Exception {
        Set<String> locations = new LinkedHashSet<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        long receiveDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500);
        byte[] search = ("M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\nMX: 2\r\n"
                + "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        try (MulticastSocket socket = new MulticastSocket()) {
            socket.setTimeToLive(2);
            socket.send(new DatagramPacket(search, search.length, InetAddress.getByName("239.255.255.250"), 1900));
            byte[] bytes = new byte[16384];
            while (System.nanoTime() < receiveDeadline) {
                socket.setSoTimeout(remainingMillis(receiveDeadline));
                DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException exhausted) {
                    break;
                }
                String[] lines = new String(packet.getData(), packet.getOffset(), packet.getLength(),
                        StandardCharsets.US_ASCII).split("\r?\n");
                if (!lines[0].matches("HTTP/1\\.[01] 200(?: .*|)")) continue;
                for (String line : lines) {
                    int colon = line.indexOf(':');
                    if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("location")) {
                        locations.add(line.substring(colon + 1).trim());
                    }
                }
            }
        }
        Map<String, Server> servers = new LinkedHashMap<>();
        IOException failures = new IOException("Discovered media servers could not be reached");
        for (String location : locations) {
            if (System.nanoTime() >= deadline) {
                failures.addSuppressed(new SocketTimeoutException("Media server discovery deadline exceeded"));
                break;
            }
            try {
                URL descriptionUrl = httpUrl(null, location);
                long fetchDeadline = Math.min(deadline, System.nanoTime() + TimeUnit.SECONDS.toNanos(2));
                Document description = xml(request(descriptionUrl, null, null, fetchDeadline));
                Element root = description.getDocumentElement();
                if (!"root".equals(root.getLocalName())) throw new IOException("Invalid UPnP description");
                String urlBase = text(root, "URLBase", false);
                URL base = urlBase.isEmpty() ? descriptionUrl : httpUrl(descriptionUrl, urlBase);
                NodeList devices = root.getElementsByTagNameNS("*", "device");
                for (int i = 0; i < devices.getLength(); i++) {
                    Element device = (Element) devices.item(i);
                    Element serviceList = child(device, "serviceList");
                    if (serviceList == null) continue;
                    for (Node node = serviceList.getFirstChild(); node != null; node = node.getNextSibling()) {
                        if (!(node instanceof Element) || !"service".equals(node.getLocalName())) continue;
                        Element service = (Element) node;
                        String type = text(service, "serviceType", true);
                        if (!type.startsWith(DIRECTORY) || !type.substring(DIRECTORY.length()).matches("[1-9][0-9]*")) continue;
                        String udn = text(device, "UDN", true);
                        Server server = new Server(udn, text(device, "friendlyName", true),
                                httpUrl(base, text(service, "controlURL", true)).toExternalForm(), type);
                        servers.put(udn, server);
                    }
                }
            } catch (Exception unavailable) {
                IOException failure = new IOException("Unable to read media server at " + location, unavailable);
                failures.addSuppressed(failure);
                LOG.log(Level.FINE, failure.getMessage(), failure);
            }
        }
        if (servers.isEmpty() && failures.getSuppressed().length > 0) throw failures;
        List<Server> result = new ArrayList<>(servers.values());
        Collections.sort(result, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return result;
    }

    public List<Item> browse(Server server, String objectId) throws Exception {
        Map<String, Item> items = new LinkedHashMap<>();
        long index = 0;
        while (true) {
            Page page = browsePage(server, objectId, false, index);
            for (Item item : page.items) items.put(item.id, item);
            index += page.returned;
            if (index >= page.total) break;
            if (page.returned == 0) throw new IOException("Media server returned an incomplete folder listing");
        }
        List<Item> result = new ArrayList<>(items.values());
        Collections.sort(result, NATURAL_ORDER);
        return result;
    }

    public Item metadata(Server server, String objectId) throws Exception {
        Page page = browsePage(server, objectId, true, 0);
        if (page.items.size() != 1 || !page.items.get(0).id.equals(objectId)) {
            throw new IOException("Video or folder is unavailable: " + objectId);
        }
        return page.items.get(0);
    }

    private Page browsePage(Server server, String objectId, boolean metadata, long index) throws Exception {
        URL control = httpUrl(null, server.controlUrl);
        if (!server.serviceType.startsWith(DIRECTORY)
                || !server.serviceType.substring(DIRECTORY.length()).matches("[1-9][0-9]*")) {
            throw new IOException("Invalid ContentDirectory service type");
        }
        String escapedId = Objects.requireNonNull(objectId).replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:Browse xmlns:u=\"" + server.serviceType + "\"><ObjectID>" + escapedId + "</ObjectID>"
                + "<BrowseFlag>" + (metadata ? "BrowseMetadata" : "BrowseDirectChildren") + "</BrowseFlag>"
                + "<Filter>*</Filter><StartingIndex>" + index + "</StartingIndex><RequestedCount>"
                + (metadata ? 1 : PAGE_SIZE) + "</RequestedCount><SortCriteria></SortCriteria>"
                + "</u:Browse></s:Body></s:Envelope>";
        Document response = xml(request(control, body.getBytes(StandardCharsets.UTF_8), server.serviceType + "#Browse",
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10)));
        Element envelope = response.getDocumentElement();
        if (!"Envelope".equals(envelope.getLocalName())) throw new IOException("Invalid SOAP response");
        Element soapBody = child(envelope, "Body");
        if (soapBody == null) throw new IOException("Missing SOAP response body");
        Element fault = child(soapBody, "Fault");
        if (fault != null) throw new IOException("ContentDirectory fault: " + fault.getTextContent().trim());
        Element browseResponse = child(soapBody, "BrowseResponse");
        if (browseResponse == null) throw new IOException("Missing Browse response");
        long returned = unsigned(text(browseResponse, "NumberReturned", true));
        long total = unsigned(text(browseResponse, "TotalMatches", true));
        Document didl = xml(text(browseResponse, "Result", true));
        Element didlRoot = didl.getDocumentElement();
        if (!"DIDL-Lite".equals(didlRoot.getLocalName())) throw new IOException("Invalid DIDL response");
        List<Item> items = new ArrayList<>();
        long count = 0;
        for (Node node = didlRoot.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element)) continue;
            boolean folder = "container".equals(node.getLocalName());
            if (!folder && !"item".equals(node.getLocalName())) continue;
            count++;
            Element entry = (Element) node;
            String id = entry.getAttribute("id");
            String parentId = entry.getAttribute("parentID");
            if (id.isEmpty() || parentId.isEmpty()) throw new IOException("Missing UPnP object identity");
            String title = text(entry, "title", true);
            String resource = "";
            if (!folder) {
                boolean video = text(entry, "class", false).startsWith("object.item.videoItem");
                for (Node resNode = entry.getFirstChild(); resNode != null; resNode = resNode.getNextSibling()) {
                    if (!(resNode instanceof Element) || !"res".equals(resNode.getLocalName())) continue;
                    Element res = (Element) resNode;
                    String[] protocol = res.getAttribute("protocolInfo").split(":", 4);
                    if (protocol.length != 4 || !protocol[0].equalsIgnoreCase("http-get")) continue;
                    String mime = protocol[2].toLowerCase(Locale.ROOT);
                    if (mime.startsWith("video/") || (video && (mime.startsWith("application/") || mime.equals("*")))) {
                        resource = httpUrl(control, res.getTextContent().trim()).toExternalForm();
                        if (mime.startsWith("video/")) break;
                    }
                }
                if (resource.isEmpty()) continue;
            }
            items.add(new Item(id, parentId, title, resource, folder));
        }
        if (count != returned || returned > total) throw new IOException("Inconsistent Browse response counts");
        return new Page(items, returned, total);
    }

    private static long unsigned(String value) throws IOException {
        if (!value.matches("[0-9]+")) throw new IOException("Invalid Browse count");
        try {
            long number = Long.parseLong(value);
            if (number > 0xffffffffL) throw new IOException("Browse count exceeds UPnP range");
            return number;
        } catch (NumberFormatException invalid) {
            throw new IOException("Invalid Browse count", invalid);
        }
    }

    private static URL httpUrl(URL base, String value) throws IOException {
        if (value.isEmpty()) throw new IOException("Empty UPnP URL");
        URL url = new URL(base, value);
        if ((!url.getProtocol().equals("http") && !url.getProtocol().equals("https")) || url.getHost().isEmpty()) {
            throw new IOException("Invalid UPnP HTTP URL");
        }
        return url;
    }

    private static String request(URL url, byte[] body, String action, long deadline) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(remainingMillis(deadline));
            connection.setReadTimeout(remainingMillis(deadline));
            connection.setInstanceFollowRedirects(false);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
                connection.setRequestProperty("SOAPACTION", "\"" + action + "\"");
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("UPnP HTTP " + status + " at " + url);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                while (true) {
                    connection.setReadTimeout(remainingMillis(deadline));
                    int count = input.read(buffer);
                    if (count == -1) break;
                    if (output.size() + count > 4 * 1024 * 1024) throw new IOException("UPnP XML response exceeds 4 MiB");
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static int remainingMillis(long deadline) throws SocketTimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new SocketTimeoutException("UPnP request deadline exceeded");
        return (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(nanos));
    }

    private static Document xml(String value) throws Exception {
        if (value.contains("<!DOCTYPE")) throw new IOException("UPnP XML cannot contain a document type");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setExpandEntityReferences(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) -> {
            throw new SAXException("External XML entities are not supported");
        });
        return builder.parse(new InputSource(new StringReader(value)));
    }

    private static Element child(Element parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && name.equals(node.getLocalName())) return (Element) node;
        }
        return null;
    }

    private static String text(Element parent, String name, boolean required) throws IOException {
        Element element = child(parent, name);
        String value = element == null ? "" : element.getTextContent().trim();
        if (required && value.isEmpty()) throw new IOException("Missing UPnP " + name);
        return value;
    }

    private static final class Page {
        final List<Item> items;
        final long returned;
        final long total;

        Page(List<Item> items, long returned, long total) {
            this.items = items;
            this.returned = returned;
            this.total = total;
        }
    }
}
