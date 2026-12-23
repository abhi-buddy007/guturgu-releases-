package com.homehub.app.feature.smartbuffer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartBufferManagerTest {

    @Test
    fun isPrivateLanHost_allowsOnlyLocalAddresses() {
        assertTrue(SmartBufferManager.isPrivateLanHost("192.168.1.10"))
        assertTrue(SmartBufferManager.isPrivateLanHost("10.0.0.5"))
        assertTrue(SmartBufferManager.isPrivateLanHost("172.16.0.1"))
        assertTrue(SmartBufferManager.isPrivateLanHost("172.31.255.254"))
        assertTrue(SmartBufferManager.isPrivateLanHost("127.0.0.1"))
        assertTrue(SmartBufferManager.isPrivateLanHost("localhost"))

        assertFalse(SmartBufferManager.isPrivateLanHost("8.8.8.8"))
        assertFalse(SmartBufferManager.isPrivateLanHost("172.15.0.1"))
        assertFalse(SmartBufferManager.isPrivateLanHost("172.32.0.1"))
        assertFalse(SmartBufferManager.isPrivateLanHost("google.com"))
        assertFalse(SmartBufferManager.isPrivateLanHost(""))
    }
}
