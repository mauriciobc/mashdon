package org.joinmastodon.android;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class GlobalUserPreferencesTest {

	@Before
	public void setUp(){
		SharedPreferences prefs=GlobalUserPreferences.getPrefs();
		prefs.edit().clear().apply();
		GlobalUserPreferences.load();
	}

	@Test
	public void quoteAlertSeenFlagPersists(){
		assertFalse(GlobalUserPreferences.isQuoteAlertSeen("followersOnly"));

		GlobalUserPreferences.setQuoteAlertSeen("followersOnly");

		assertTrue(GlobalUserPreferences.isQuoteAlertSeen("followersOnly"));
	}
}

