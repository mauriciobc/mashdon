package org.joinmastodon.android.algorithm;

import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.Mockito.mock;

public class FeedEngineFactoryTest {

    @Before
    public void setup() {
        FeedEngineFactory.clearAll();
        FeedEngineFactory.provider = id -> mock(FeedEngine.class);
    }

    @Test
    public void testGetOrCreate_SameAccount_ReturnsSameInstance() {
        FeedEngine engine1 = FeedEngineFactory.getOrCreate("account_A");
        FeedEngine engine2 = FeedEngineFactory.getOrCreate("account_A");
        
        assertNotNull(engine1);
        assertEquals("Should return the exact same instance for the same account", engine1, engine2);
    }

    @Test
    public void testGetOrCreate_DifferentAccounts_ReturnDifferentInstances() {
        FeedEngine engine1 = FeedEngineFactory.getOrCreate("account_A");
        FeedEngine engine2 = FeedEngineFactory.getOrCreate("account_B");
        
        assertNotNull(engine1);
        assertNotNull(engine2);
        assertNotEquals("Should return different instances for different accounts", engine1, engine2);
    }

    @Test
    public void testClearAll_ResetsInstances() {
        FeedEngine engine1 = FeedEngineFactory.getOrCreate("account_A");
        FeedEngineFactory.clearAll();
        FeedEngine engine2 = FeedEngineFactory.getOrCreate("account_A");
        
        assertNotEquals("Should return a new instance after clearAll() is called", engine1, engine2);
    }

    @Test
    public void testClear_RemovesSpecificInstance() {
        FeedEngine engineA1 = FeedEngineFactory.getOrCreate("account_A");
        FeedEngine engineB1 = FeedEngineFactory.getOrCreate("account_B");
        
        FeedEngineFactory.destroy("account_A");
        
        FeedEngine engineA2 = FeedEngineFactory.getOrCreate("account_A");
        FeedEngine engineB2 = FeedEngineFactory.getOrCreate("account_B");
        
        assertNotEquals("Should return a new instance for the cleared account", engineA1, engineA2);
        assertEquals("Should return the same instance for the uncleared account", engineB1, engineB2);
    }
}
