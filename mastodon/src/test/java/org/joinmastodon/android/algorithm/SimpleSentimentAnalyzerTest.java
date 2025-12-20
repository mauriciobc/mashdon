package org.joinmastodon.android.algorithm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.Executors;

public class SimpleSentimentAnalyzerTest {

    private SimpleSentimentAnalyzer analyzer;
    private TextProcessor textProcessor;

    @Before
    public void setUp() {
        textProcessor = new TextProcessor();
        // Use an actual ExecutorService implementation that runs synchronously
        java.util.concurrent.ExecutorService directExecutor = new java.util.concurrent.AbstractExecutorService() {
            @Override
            public void shutdown() {
            }

            @Override
            public java.util.List<Runnable> shutdownNow() {
                return java.util.Collections.emptyList();
            }

            @Override
            public boolean isShutdown() {
                return false;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public boolean awaitTermination(long timeout, java.util.concurrent.TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
        analyzer = new SimpleSentimentAnalyzer(textProcessor, directExecutor);
    }

    @Test
    public void testSentimentAnalysis() {
        String json = "{\"en\":{\"positive\":[\"good\"],\"negative\":[\"bad\"],\"intensifiers\":{\"very\":1.5},\"negators\":[\"not\"]}}";

        System.out.println("Test JSON length: " + json.length());
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        System.out.println("Test JSON bytes: " + bytes.length);

        analyzer.loadFromStream(new ByteArrayInputStream(bytes));

        // Basic positive
        double positiveRes = analyzer.analyzeSentiment("This is good", "en");
        System.out.println("Sentiment 'This is good': " + positiveRes);
        assertTrue("Expected positive sentiment, got: " + positiveRes, positiveRes > 0);

        // Basic negative
        double negativeRes = analyzer.analyzeSentiment("This is bad", "en");
        System.out.println("Sentiment 'This is bad': " + negativeRes);
        assertTrue("Expected negative sentiment, got: " + negativeRes, negativeRes < 0);

        // Intensifier
        double good = analyzer.analyzeSentiment("good", "en");
        double veryGood = analyzer.analyzeSentiment("very good", "en");
        System.out.println("Sentiment 'good': " + good + ", 'very good': " + veryGood);
        assertTrue("Intensifier should increase score", veryGood > good);

        // Negation
        double notGood = analyzer.analyzeSentiment("not good", "en");
        System.out.println("Sentiment 'not good': " + notGood);
        assertTrue("Negation of positive should be negative", notGood < 0);

        // Language fallback
        double fallbackRes = analyzer.analyzeSentiment("This is good", "pt");
        System.out.println("Sentiment 'This is good' (fallback): " + fallbackRes);
        assertTrue("Fallback to English should work", fallbackRes > 0);
    }

    @Test
    public void testAvailableLanguages() {
        String json = "{\"en\": {}, \"pt\": {}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        Set<String> langs = analyzer.getAvailableLanguages();
        System.out.println("Available languages: " + langs);
        assertTrue("Should contain 'en'", langs.contains("en"));
        assertTrue("Should contain 'pt'", langs.contains("pt"));
        assertEquals("Should have 2 languages", 2, langs.size());
    }

    @Test
    public void testWeightedLexicon() {
        String json = "{\"en\":{\"lexicon\":{\"excellent\":3.2,\"good\":1.9,\"bad\":-1.8}}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        double excellent = analyzer.analyzeSentiment("excellent", "en");
        double good = analyzer.analyzeSentiment("good", "en");
        System.out.println("Sentiment 'excellent': " + excellent + ", 'good': " + good);
        assertTrue("excellent should be > good", excellent > good);
    }

    @Test
    public void testContrastLogic() {
        String json = "{\"en\":{\"lexicon\":{\"great\":2.5,\"slow\":-1.5},\"contrast\":[\"but\"]}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        double withContrast = analyzer.analyzeSentiment("great but slow", "en");
        System.out.println("Sentiment 'great but slow': " + withContrast);
        assertTrue("Contrast should make result negative", withContrast < 0);
    }

    @Test
    public void testEmojis() {
        // heart emoji unicode: \u2764
        String json = "{\"en\":{\"emojis\":{\"\\u2764\":3.2}}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        double result = analyzer.analyzeSentiment("Love this \u2764", "en");
        System.out.println("Sentiment 'Love this \u2764': " + result);
        assertTrue("Emoji should add positive sentiment", result > 0);
    }

    @Test
    public void testEmojiVariationSelectorFE0F() {
        // "❤️" = U+2764 U+FE0F. Many real-world texts include FE0F.
        String json = "{\"en\":{\"emojis\":{\"❤️\":3.2}}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        double result = analyzer.analyzeSentiment("❤️", "en");
        System.out.println("Sentiment '❤️': " + result);
        assertTrue("Emoji-only post with FE0F should be positive", result > 0);
    }

    @Test
    public void testAllCapsBoost() {
        String json = "{\"en\":{\"lexicon\":{\"amazing\":2.5}}}";
        analyzer.loadFromStream(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        double normal = analyzer.analyzeSentiment("amazing", "en");
        double caps = analyzer.analyzeSentiment("AMAZING", "en");
        System.out.println("Sentiment 'amazing': " + normal + ", 'AMAZING': " + caps);
        assertTrue("ALL CAPS should boost", caps > normal);
    }
}
