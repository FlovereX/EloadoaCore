package dev.eloadoa.core.proxy;

import java.nio.ByteBuffer;
import java.util.UUID;

/** Fixed-size protocol between authenticated proxy and verification backend. */
final class WaitWire {
    static final String CHANNEL="eloadoa:wait";
    static final byte REQUEST=1,ELIGIBLE=2,NOT_LISTED=3,UNKNOWN=4;
    record Packet(byte kind,UUID nonce){}
    private WaitWire(){}
    static byte[] encode(byte kind,UUID nonce){
        if(kind<REQUEST||kind>UNKNOWN)throw new IllegalArgumentException("Invalid wait packet");
        return ByteBuffer.allocate(18).put((byte)1).put(kind).putLong(nonce.getMostSignificantBits()).putLong(nonce.getLeastSignificantBits()).array();
    }
    static Packet decode(byte[] data){
        if(data==null||data.length!=18)throw new IllegalArgumentException("Invalid wait packet size");
        var buffer=ByteBuffer.wrap(data);
        byte version=buffer.get(),kind=buffer.get();
        if(version!=1||kind<REQUEST||kind>UNKNOWN)throw new IllegalArgumentException("Invalid wait packet header");
        return new Packet(kind,new UUID(buffer.getLong(),buffer.getLong()));
    }
}
