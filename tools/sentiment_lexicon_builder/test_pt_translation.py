#!/usr/bin/env python3
"""Test script for PT translation with retry logic and progress indicators"""
import sys
import time
from datetime import datetime
sys.path.insert(0, '/home/mauriciobc/Documentos/Code/moshidon/tools/sentiment_lexicon_builder')

from translate_lexicon import translate_to_languages
from download_sources import load_sources
from filter_lexicon import filter_top_words, to_lexicon_map

def print_progress(step, total_steps, message):
    """Print progress indicator"""
    timestamp = datetime.now().strftime("%H:%M:%S")
    print(f"\n[{step}/{total_steps}] {message} [{timestamp}]")
    print("=" * 70)

def print_status(message, status="INFO"):
    """Print status message"""
    timestamp = datetime.now().strftime("%H:%M:%S")
    icons = {"INFO": "ℹ️", "SUCCESS": "✅", "WARNING": "⚠️", "ERROR": "❌"}
    print(f"{icons.get(status, '•')} [{timestamp}] {message}")

total_steps = 4
step = 1

print("\n" + "=" * 70)
print("🚀 PT Translation Test Script")
print("=" * 70)

print_progress(step, total_steps, "Loading sources (VADER + AFINN)...")
start_time = time.time()
vader, afinn = load_sources()
elapsed = time.time() - start_time
print_status(f"Loaded {len(vader)} VADER entries, {len(afinn)} AFINN entries ({elapsed:.1f}s)", "SUCCESS")

step += 1
print_progress(step, total_steps, "Filtering top 50 EN tokens...")
start_time = time.time()
scored = filter_top_words(vader, afinn, target=50)
lexicon_en = to_lexicon_map(scored)
elapsed = time.time() - start_time
print_status(f"Selected {len(lexicon_en)} EN tokens ({elapsed:.1f}s)", "SUCCESS")
print(f"Sample tokens: {list(lexicon_en.keys())[:5]}")

step += 1
print_progress(step, total_steps, "Translating to PT via LibreTranslate...")
print_status("This may take several minutes due to rate limiting and retries", "WARNING")
print_status("Using batch_size=10, rate_limit=3.0s, max_retries=8", "INFO")
start_time = time.time()

try:
    result = translate_to_languages(lexicon_en, target_langs=['pt'], batch_size=10)
    elapsed = time.time() - start_time
    pt_size = len(result.get('pt', {}))
    
    step += 1
    print_progress(step, total_steps, "Results")
    print_status(f"Translation completed in {elapsed:.1f}s", "SUCCESS")
    print_status(f"PT lexicon size: {pt_size} words", "INFO" if pt_size > 0 else "WARNING")
    
    if pt_size > 0:
        print_status("SUCCESS: Translations generated!", "SUCCESS")
        # Show sample
        pt_lex = result.get('pt', {})
        sample = list(pt_lex.items())[:5]
        print("\nSample translations:")
        for pt_word, score in sample:
            print(f"  • {pt_word}: {score}")
        
        # Show coverage
        coverage = (pt_size / len(lexicon_en)) * 100
        print_status(f"Coverage: {coverage:.1f}% ({pt_size}/{len(lexicon_en)} tokens translated)", "INFO")
    else:
        print_status("FAILED: No translations generated", "ERROR")
        print_status("Possible causes:", "WARNING")
        print("  • API rate limiting (HTTP 429)")
        print("  • Network issues")
        print("  • API service unavailable")
        print("\nRecommendation: Use local LibreTranslate instance:")
        print("  docker run -ti --rm -p 5000:5000 libretranslate/libretranslate")
        print("  Then run with: --libretranslate-url http://localhost:5000")
        
except KeyboardInterrupt:
    print_status("Interrupted by user", "WARNING")
    sys.exit(1)
except Exception as e:
    print_status(f"Error: {type(e).__name__}: {str(e)}", "ERROR")
    import traceback
    traceback.print_exc()
    sys.exit(1)

print("\n" + "=" * 70)
print("✅ Test completed")
print("=" * 70 + "\n")

