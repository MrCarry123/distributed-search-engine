package cis5550.webserver;

import java.util.concurrent.ConcurrentHashMap;

public class SessionImpl implements Session {

    private final String id;
    private final long creationTime;
    private long lastAccessedTime;

    // Default expiration time of 5 minutes
    private int maxActiveInterval = 300;

    private boolean valid = true;

    // Store session attributes
    private final ConcurrentHashMap<String, Object> attributes =
        new ConcurrentHashMap<>();

    // Constructor
    public SessionImpl(String id) {

        this.id = id;
        this.creationTime = System.currentTimeMillis();
        this.lastAccessedTime = creationTime;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public long creationTime() {
        return creationTime;
    }

    @Override
    public synchronized long lastAccessedTime() {
        return lastAccessedTime;
    }

    @Override
    public synchronized void maxActiveInterval(int seconds) {
        maxActiveInterval = seconds;
    }

    @Override
    public synchronized void invalidate() {
        valid = false;
        attributes.clear();
    }

    @Override
    public Object attribute(String name) {
        return attributes.get(name);
    }

    @Override
    public void attribute(String name, Object value) {
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
    }

    // Check whether the session has expired
    public synchronized boolean isExpired() {

        long currentTime = System.currentTimeMillis();

        return !valid ||
            currentTime - lastAccessedTime >=
                maxActiveInterval * 1000L;
    }

    // Refresh only an active session
    public synchronized boolean access() {

        if (isExpired()) {
            return false;
        }

        lastAccessedTime = System.currentTimeMillis();

        return true;
    }
}