package dev.faikstark.desktunnel;

/** Aracı sunucu (WsClient) ya da kod ile tanışma (Link). */
interface Signal {
    void send(String text);
    void close();
}
