#!/usr/bin/env python3
from __future__ import annotations

import argparse
import sys
from pathlib import Path

from tqdm import tqdm

from config import DEFAULT_CONFIG
from download_sources import load_sources
from filter_lexicon import filter_top_words, to_lexicon_map
from merge_lexicon import merge_with_existing
from normalize_weights import normalize_all_weights
from translate_lexicon import translate_to_languages
from util import ensure_dir, write_json


def parse_args() -> argparse.Namespace:
    p = argparse.ArgumentParser(description="VADER Lexicon Scaling Pipeline")
    p.add_argument(
        "--libretranslate-url",
        default=DEFAULT_CONFIG.libretranslate_url,
        help="LibreTranslate URL. Use 'http://localhost:5000' for local instance (recommended to avoid rate limits)."
    )
    p.add_argument("--target-size", type=int, default=DEFAULT_CONFIG.target_size_per_lang)
    p.add_argument(
        "--output",
        default="../../mastodon/src/main/res/raw/sentiment_words.json",
        help="Path to sentiment_words.json (will be modified by merge step).",
    )
    p.add_argument(
        "--dry-run",
        action="store_true",
        help="Do not modify sentiment_words.json; instead write merged preview to tools/sentiment_lexicon_builder/output/",
    )
    p.add_argument(
        "--batch-size",
        type=int,
        default=50,
        help="LibreTranslate batch size (client side chunking).",
    )
    return p.parse_args()


def main() -> None:
    args = parse_args()
    ensure_dir(DEFAULT_CONFIG.intermediate_dir)
    ensure_dir(DEFAULT_CONFIG.output_dir)

    print("\n" + "="*70)
    print("🚀 VADER Lexicon Scaling Pipeline")
    print("="*70)
    print(f"Target size: {args.target_size} words per language")
    print(f"Output: {args.output}")
    print("="*70 + "\n")

    # [1/6] Loading sources
    with tqdm(total=1, desc="[1/6] Loading sources", bar_format="{l_bar}{bar}| {desc}") as pbar:
        vader, afinn = load_sources()
        pbar.update(1)
        pbar.set_postfix({"vader": len(vader), "afinn": len(afinn)})

    # [2/6] Filtering
    with tqdm(total=1, desc="[2/6] Filtering top EN tokens", bar_format="{l_bar}{bar}| {desc}") as pbar:
        scored = filter_top_words(vader, afinn, target=args.target_size)
        lexicon_en = to_lexicon_map(scored)
        pbar.update(1)
        pbar.set_postfix({"selected": len(lexicon_en)})

    # Persist intermediate EN for debugging/repro
    write_json(Path(DEFAULT_CONFIG.intermediate_dir) / "lexicon_en_filtered.json", lexicon_en)

    # [3/6] Translating
    print("\n[3/6] Translating to target languages via LibreTranslate...")
    multilingual = translate_to_languages(
        lexicon_en,
        libretranslate_url=args.libretranslate_url,
        batch_size=args.batch_size,
    )
    print(f"✓ Translated to {len(multilingual)} languages: {', '.join(sorted(multilingual.keys()))}")

    # [4/6] Normalizing
    with tqdm(total=1, desc="[4/6] Normalizing weights", bar_format="{l_bar}{bar}| {desc}") as pbar:
        multilingual_norm = normalize_all_weights(multilingual)
        pbar.update(1)
        total_words = sum(len(lex) for lex in multilingual_norm.values())
        pbar.set_postfix({"total_words": total_words})
    write_json(Path(DEFAULT_CONFIG.intermediate_dir) / "lexicon_multilingual_norm.json", multilingual_norm)

    # [5/6] Merging
    print("\n[5/6] Merging with existing sentiment_words.json...")
    output_path = Path(args.output)
    if args.dry_run:
        # Copy existing into preview file and merge into preview
        preview_path = Path(DEFAULT_CONFIG.output_dir) / "sentiment_words_preview.json"
        if output_path.exists():
            preview_path.write_text(output_path.read_text(encoding="utf-8"), encoding="utf-8")
        else:
            # Use example as base
            example_path = output_path.parent / "sentiment_words_v2_example.json"
            if example_path.exists():
                preview_path.write_text(example_path.read_text(encoding="utf-8"), encoding="utf-8")
        stats = merge_with_existing(multilingual_norm, str(preview_path), target_size_per_lang=args.target_size)
        print(f"\n[6/6] ✓ Done (dry-run). Preview written to: {preview_path}")
        _print_merge_stats(stats, multilingual_norm)
        return

    stats = merge_with_existing(multilingual_norm, str(output_path), target_size_per_lang=args.target_size)
    print(f"\n[6/6] ✓ Done. Updated: {output_path}")
    _print_merge_stats(stats, multilingual_norm)


def _print_merge_stats(final_doc: dict, generated: dict) -> None:
    """Print statistics about the merge operation"""
    print("\n" + "="*70)
    print("📊 Merge Statistics")
    print("="*70)
    
    for lang in sorted(generated.keys()):
        if lang == "_metadata":
            continue
        lang_obj = final_doc.get(lang, {})
        lexicon = lang_obj.get("lexicon", {})
        gen_lex = generated.get(lang, {})
        
        before_count = len(lexicon) - len(gen_lex) + len(set(gen_lex.keys()) & set(lexicon.keys()))
        after_count = len(lexicon)
        added = after_count - before_count
        
        print(f"\n{lang.upper()}:")
        print(f"  Before: {before_count} words")
        print(f"  After:  {after_count} words")
        print(f"  Added:  {added:+d} words")
        if gen_lex:
            coverage = (len(set(gen_lex.keys()) & set(lexicon.keys())) / len(gen_lex) * 100) if gen_lex else 0
            print(f"  Coverage: {coverage:.1f}% of generated words merged")
    
    print("="*70 + "\n")


if __name__ == "__main__":
    main()


