package com.liveops.service;

public interface RealtimeBroadcaster {
    void broadcast(String destination, Object payload);
}
