package dev.faikstark.desktunnel;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Java tarafının PC koduyla uyumunu sınamak için (test/interop.js çalıştırır). */
public class InteropMain {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("seal")) {
            Seal s = new Seal(args[1]);
            System.out.println(s.topic);
            System.out.println(s.seal(new String(Base64.getDecoder().decode(args[2]), "UTF-8")));
        } else if (args[0].equals("open")) System.out.println(Base64.getEncoder().encodeToString(new Seal(args[1]).open(args[2]).getBytes("UTF-8")));
        else if (args[0].equals("frames")) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            Frames.write(o, Frames.JSON, "{\"t\":\"hello\"}".getBytes("UTF-8"));
            byte[] big = new byte[70000];
            big[0] = 1; big[69999] = 7;
            Frames.write(o, Frames.VIDEO, big);
            System.out.println(Base64.getEncoder().encodeToString(o.toByteArray()));
        } else if (args[0].equals("serve")) {
            WsServer s = new WsServer(0, new WsServer.Listener() {
                public void message(WsServer.Conn c, String t) { c.send(t); }
                public void gone(WsServer.Conn c) { System.out.println("gone"); System.exit(0); }
            });
            System.out.println(s.port());
            System.out.flush();
            Thread.sleep(10000);
        } else if (args[0].equals("recvbig")) {
            LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
            new WsClient(args[1], new WsClient.Listener() {
                public void open() { }
                public void message(String t) { q.add(t); }
                public void closed(String r) { }
            });
            for (int i = 0; i < 2; i++) { System.out.println(q.poll(8, TimeUnit.SECONDS)); System.out.flush(); }
        } else if (args[0].equals("recv")) {
            LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
            new WsClient(args[1], new WsClient.Listener() {
                public void open() { }
                public void message(String t) { q.add(t); }
                public void closed(String r) { }
            });
            System.out.println(q.poll(8, TimeUnit.SECONDS));
        } else {
            LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
            WsClient ws = new WsClient(WsClient.url(args[1]), new WsClient.Listener() {
                public void open() { q.add("open"); }
                public void message(String t) { q.add(t); }
                public void closed(String r) { q.add("closed " + r); }
            });
            expect(q, "open");
            ws.send("{\"t\":\"join\",\"room\":\"JAVA1234\",\"role\":\"host\"}");
            expect(q, "\"joined\"");
            System.out.println("ready");
            expect(q, "\"peer\"");
            StringBuilder big = new StringBuilder();
            for (int i = 0; i < 70000; i++) big.append('x');
            ws.send("{\"t\":\"sig\",\"data\":{\"type\":\"offer\",\"sdp\":\"" + big + "\"}}");
            String back = expect(q, "\"sig\"");
            System.out.println("got " + back.length());
            ws.close();
        }
        System.exit(0);
    }

    private static String expect(LinkedBlockingQueue<String> q, String part) throws Exception {
        String s = q.poll(8, TimeUnit.SECONDS);
        if (s == null || !s.contains(part)) throw new AssertionError("beklenen " + part + " gelen " + s);
        return s;
    }
}
