from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, Iterable, Tuple

from util import read_json, write_json


def _ensure_lang_obj(doc: Dict[str, Any], lang: str) -> Dict[str, Any]:
    if lang not in doc or not isinstance(doc[lang], dict):
        doc[lang] = {}
    return doc[lang]


def _ensure_v2_shape(lang_obj: Dict[str, Any]) -> None:
    # Ensure keys exist with correct types
    if "lexicon" not in lang_obj or not isinstance(lang_obj["lexicon"], dict):
        lang_obj["lexicon"] = {}
    if "boosters" not in lang_obj or not isinstance(lang_obj["boosters"], dict):
        lang_obj["boosters"] = {}
    if "negators" not in lang_obj or not isinstance(lang_obj["negators"], dict):
        # Accept legacy list; but we keep dict in v2 output
        lang_obj["negators"] = {}
    if "contrast" not in lang_obj or not isinstance(lang_obj["contrast"], list):
        lang_obj["contrast"] = []
    if "emojis" not in lang_obj or not isinstance(lang_obj["emojis"], dict):
        lang_obj["emojis"] = {}


def merge_with_existing(
    generated_multilingual: Dict[str, Dict[str, float]],
    existing_json_path: str,
    *,
    target_size_per_lang: int = 3000,
) -> Dict[str, Any]:
    """
    Merge generated lexicons into existing sentiment_words.json.
    Rules:
    - Preserve existing weights (manual curation wins)
    - Add missing words until target size
    - Keep boosters/negators/contrast/emojis as-is if present
    - Convert legacy v1 languages to v2 output shape (lexicon map) when generated exists
    """
    path = Path(existing_json_path)
    
    # Se o arquivo não existir, criar estrutura base vazia ou usar exemplo
    if not path.exists():
        # Tentar usar o exemplo como base
        example_path = path.parent / "sentiment_words_v2_example.json"
        if example_path.exists():
            doc = read_json(example_path)
        else:
            # Criar estrutura vazia
            doc = {
                "_metadata": {
                    "version": "2.1.0",
                    "schema": "VADER-ready weighted lexicon",
                    "score_range": "-4.0 to +4.0",
                    "languages": list(generated_multilingual.keys()),
                    "notes": "Generated lexicon via tools/sentiment_lexicon_builder."
                }
            }
    else:
        doc = read_json(existing_json_path)

    # Update metadata
    meta = doc.get("_metadata", {})
    if not isinstance(meta, dict):
        meta = {}
    meta["version"] = meta.get("version", "2.1.0")
    meta["schema"] = "VADER-ready weighted lexicon"
    meta["score_range"] = "-4.0 to +4.0"
    meta["notes"] = meta.get("notes", "") + " Generated lexicon merged via tools/sentiment_lexicon_builder."
    doc["_metadata"] = meta

    for lang, gen_lex in generated_multilingual.items():
        if lang == "_metadata":
            continue

        lang_obj = _ensure_lang_obj(doc, lang)

        # Convert v1 to v2 if needed: if it has positive/negative arrays but no lexicon map.
        if "lexicon" not in lang_obj and ("positive" in lang_obj or "negative" in lang_obj):
            lexicon: Dict[str, float] = {}
            for w in lang_obj.get("positive", []) or []:
                if isinstance(w, str):
                    lexicon[w.lower()] = 1.0
            for w in lang_obj.get("negative", []) or []:
                if isinstance(w, str):
                    lexicon[w.lower()] = -1.0
            lang_obj["lexicon"] = lexicon
            # Keep legacy fields for safety (parser is retro-compatible), but v2 consumers use lexicon.

        _ensure_v2_shape(lang_obj)

        existing_lex: Dict[str, float] = lang_obj["lexicon"]

        # Fill missing tokens from generated, but do not overwrite existing curated entries
        initial_size = len(existing_lex)
        added = 0
        skipped = 0
        
        from tqdm import tqdm
        for token, score in tqdm(gen_lex.items(), desc=f"  Merging {lang}", leave=False, unit="words"):
            if token in existing_lex:
                skipped += 1
                continue
            existing_lex[token] = float(score)
            added += 1
            if len(existing_lex) >= target_size_per_lang:
                break

        lang_obj["lexicon"] = existing_lex
        
        # Log merge stats
        if added > 0 or skipped > 0:
            print(f"    {lang}: {initial_size} → {len(existing_lex)} words (+{added}, skipped {skipped} duplicates)")

    # Garantir que o diretório existe
    path.parent.mkdir(parents=True, exist_ok=True)
    write_json(existing_json_path, doc)
    return doc


