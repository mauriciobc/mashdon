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
		// Garantir que a chave específica está limpa para o teste ser determinístico
		prefs.edit().remove("quote_alert_seen_followersOnly").apply();
		GlobalUserPreferences.load();
	}

	@Test
	public void quoteAlertSeenFlagPersists(){
		// Verificar estado inicial
		assertFalse(GlobalUserPreferences.isQuoteAlertSeen("followersOnly"));
		
		// Verificar que não está persistido no SharedPreferences
		SharedPreferences prefs = GlobalUserPreferences.getPrefs();
		assertFalse("Chave não deve existir inicialmente no SharedPreferences",
				prefs.getBoolean("quote_alert_seen_followersOnly", false));

		// Definir o valor
		GlobalUserPreferences.setQuoteAlertSeen("followersOnly");

		// Verificar que o valor foi persistido diretamente no SharedPreferences
		assertTrue("Valor deve estar persistido no SharedPreferences",
				prefs.getBoolean("quote_alert_seen_followersOnly", false));
		
		// Verificar que o getter também retorna o valor correto
		assertTrue(GlobalUserPreferences.isQuoteAlertSeen("followersOnly"));
	}
}

