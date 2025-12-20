from __future__ import annotations

import json
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Iterable, List, Sequence

import requests
from tqdm import tqdm

from config import DEFAULT_CONFIG
from util import RateLimit, ensure_dir, normalize_token, read_json, sha256_text, write_json

# #region agent log
DEBUG_LOG_PATH = "/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log"
# #endregion


@dataclass(frozen=True)
class TranslationResult:
    source_lang: str
    target_lang: str
    mapping: Dict[str, str]  # en_token -> translated_token


def _languages(url: str) -> List[dict]:
    # #region agent log
    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "E", "location": "translate_lexicon.py:23", "message": "_languages entry", "data": {"url": url}, "timestamp": int(time.time() * 1000)}) + "\n")
    # #endregion
    resp = requests.get(f"{url.rstrip('/')}/languages", timeout=60)
    resp.raise_for_status()
    result = resp.json()
    # #region agent log
    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "E", "location": "translate_lexicon.py:27", "message": "_languages result", "data": {"count": len(result), "codes": [l.get("code") for l in result[:10]]}, "timestamp": int(time.time() * 1000)}) + "\n")
    # #endregion
    return result


def _translate_batch(url: str, *, q: List[str], source: str, target: str) -> List[str]:
    """
    LibreTranslate /translate accepts either a string q or an array q in some deployments.
    We'll send one-by-one to be maximally compatible (but still grouped via loop in caller).
    Implements retry with exponential backoff for rate limiting (429).
    """
    # #region agent log
    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "A", "location": "translate_lexicon.py:28", "message": "_translate_batch entry", "data": {"url": url, "source": source, "target": target, "batch_size": len(q), "sample_tokens": q[:3]}, "timestamp": int(time.time() * 1000)}) + "\n")
    # #endregion
    out: List[str] = []
    status_400_count = 0
    status_429_count = 0
    exception_count = 0
    success_count = 0
    
    for text in q:
        payload = {"q": text, "source": source, "target": target, "format": "text"}
        max_retries = 8  # Increased retries
        retry_delay = 5.0  # Start with 5 seconds (longer initial delay)
        
        for attempt in range(max_retries):
            try:
                resp = requests.post(f"{url.rstrip('/')}/translate", json=payload, timeout=60)
                
                if resp.status_code == 429:
                    # Rate limited - retry with exponential backoff
                    status_429_count += 1
                    # Check for Retry-After header
                    retry_after = resp.headers.get("Retry-After")
                    if retry_after:
                        try:
                            retry_delay = float(retry_after) + 1.0  # Add 1s buffer
                        except ValueError:
                            pass  # Use calculated delay
                    
                    if attempt < max_retries - 1:
                        # #region agent log
                        with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                            f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "A", "location": "translate_lexicon.py:45", "message": "HTTP 429 retry", "data": {"token": text, "target": target, "attempt": attempt + 1, "retry_delay": retry_delay, "retry_after_header": retry_after}, "timestamp": int(time.time() * 1000)}) + "\n")
                        # #endregion
                        time.sleep(retry_delay)
                        retry_delay = min(retry_delay * 1.8, 120.0)  # Exponential backoff capped at 120s
                        continue
                    else:
                        # #region agent log
                        with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                            f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "A", "location": "translate_lexicon.py:53", "message": "HTTP 429 max retries", "data": {"token": text, "target": target, "attempts": max_retries}, "timestamp": int(time.time() * 1000)}) + "\n")
                        # #endregion
                        out.append("")
                        break
                
                if resp.status_code >= 400:
                    # Other 4xx/5xx errors - non-retryable
                    # #region agent log
                    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                        f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "A", "location": "translate_lexicon.py:61", "message": "HTTP 400+ response", "data": {"status_code": resp.status_code, "token": text, "target": target}, "timestamp": int(time.time() * 1000)}) + "\n")
                    # #endregion
                    status_400_count += 1
                    out.append("")
                    break
                
                # Success
                data = resp.json()
                translated = data.get("translatedText", "") or ""
                # #region agent log
                with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                    f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "B", "location": "translate_lexicon.py:72", "message": "Translation success", "data": {"token": text, "translated": translated, "target": target, "empty": not translated, "attempt": attempt + 1}, "timestamp": int(time.time() * 1000)}) + "\n")
                # #endregion
                if translated:
                    success_count += 1
                out.append(translated)
                break  # Success, exit retry loop
                
            except Exception as e:
                if attempt < max_retries - 1:
                    # #region agent log
                    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                        f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "B", "location": "translate_lexicon.py:84", "message": "Exception retry", "data": {"token": text, "target": target, "error_type": type(e).__name__, "attempt": attempt + 1, "retry_delay": retry_delay}, "timestamp": int(time.time() * 1000)}) + "\n")
                    # #endregion
                    time.sleep(retry_delay)
                    retry_delay *= 2
                    continue
                else:
                    # #region agent log
                    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                        f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "B", "location": "translate_lexicon.py:91", "message": "Exception max retries", "data": {"token": text, "target": target, "error_type": type(e).__name__, "error_msg": str(e)[:100], "attempts": max_retries}, "timestamp": int(time.time() * 1000)}) + "\n")
                    # #endregion
                    exception_count += 1
                    out.append("")
                    break
    
    # #region agent log
    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps({"sessionId": "debug-session", "runId": "post-fix", "hypothesisId": "A,B", "location": "translate_lexicon.py:98", "message": "_translate_batch summary", "data": {"target": target, "total": len(q), "success": success_count, "status_429": status_429_count, "status_400": status_400_count, "exceptions": exception_count, "empty_results": len([x for x in out if not x])}, "timestamp": int(time.time() * 1000)}) + "\n")
    # #endregion
    return out


def translate_to_languages(
    lexicon_en: Dict[str, float],
    *,
    libretranslate_url: str = DEFAULT_CONFIG.libretranslate_url,
    source_lang: str = DEFAULT_CONFIG.source_lang,
    target_langs: Sequence[str] = DEFAULT_CONFIG.target_langs,
    batch_size: int = 10,  # Reduced batch size to minimize rate limiting
    rate_limit: RateLimit = RateLimit(3.0),  # Increased to 3.0s between batches to avoid rate limits
    cache_dir: str | Path = DEFAULT_CONFIG.intermediate_dir,
) -> Dict[str, Dict[str, float]]:
    """
    Translates EN tokens to all target languages and returns:
    {
      'en': {token: score},
      'pt': {translated_token: score},
      ...
    }
    """
    ensure_dir(cache_dir)

    supported = {lang["code"] for lang in _languages(libretranslate_url)}
    targets = [t for t in target_langs if t in supported]
    missing = [t for t in target_langs if t not in supported]
    # #region agent log
    with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "E", "location": "translate_lexicon.py:72", "message": "Language support check", "data": {"supported": list(supported), "target_langs": list(target_langs), "targets": targets, "missing": missing, "pt_supported": "pt" in supported}, "timestamp": int(time.time() * 1000)}) + "\n")
    # #endregion
    if missing:
        print(f"[translate] WARNING: LibreTranslate missing languages: {missing}. They will be skipped.")

    tokens = list(lexicon_en.keys())
    result: Dict[str, Dict[str, float]] = {"en": dict(lexicon_en)}

    for tgt in targets:
        cache_key = sha256_text(
            json.dumps(
                {
                    "src": source_lang,
                    "tgt": tgt,
                    "tokens": tokens,
                },
                ensure_ascii=False,
                sort_keys=True,
            )
        )
        cache_path = Path(cache_dir) / f"translate_{source_lang}_to_{tgt}_{cache_key}.json"

        if cache_path.exists():
            # #region agent log
            with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "D", "location": "translate_lexicon.py:93", "message": "Cache exists, loading", "data": {"target": tgt, "cache_path": str(cache_path)}, "timestamp": int(time.time() * 1000)}) + "\n")
            # #endregion
            cached = read_json(cache_path)
            mapping: Dict[str, str] = cached["mapping"]
            # #region agent log
            with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "D", "location": "translate_lexicon.py:96", "message": "Cache loaded", "data": {"target": tgt, "mapping_size": len(mapping), "empty": len(mapping) == 0}, "timestamp": int(time.time() * 1000)}) + "\n")
            # #endregion
        else:
            # #region agent log
            with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "D", "location": "translate_lexicon.py:98", "message": "Cache missing, translating", "data": {"target": tgt, "total_tokens": len(tokens)}, "timestamp": int(time.time() * 1000)}) + "\n")
            # #endregion
            mapping = {}
            normalized_empty_count = 0
            for i in tqdm(range(0, len(tokens), batch_size), desc=f"translate {source_lang}->{tgt}"):
                batch = tokens[i : i + batch_size]
                translated = _translate_batch(libretranslate_url, q=batch, source=source_lang, target=tgt)
                for src_token, translated_text in zip(batch, translated):
                    translated_token = normalize_token(translated_text, replace_spaces_with_underscore=True, strip_diacritics=True)
                    # #region agent log
                    if not translated_token and translated_text:
                        with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                            f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "C", "location": "translate_lexicon.py:107", "message": "normalize_token returned empty", "data": {"target": tgt, "src_token": src_token, "translated_text": translated_text, "normalized_empty": True}, "timestamp": int(time.time() * 1000)}) + "\n")
                    # #endregion
                    if not translated_token:
                        normalized_empty_count += 1
                        continue
                    mapping[src_token] = translated_token
                rate_limit.wait()
            # #region agent log
            with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
                f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "C", "location": "translate_lexicon.py:115", "message": "Translation loop complete", "data": {"target": tgt, "mapping_size": len(mapping), "normalized_empty_count": normalized_empty_count, "total_tokens": len(tokens)}, "timestamp": int(time.time() * 1000)}) + "\n")
            # #endregion

            write_json(
                cache_path,
                {"source_lang": source_lang, "target_lang": tgt, "mapping": mapping},
            )

        # Build translated lexicon (translated_token -> score)
        lex_tgt: Dict[str, float] = {}
        missing_count = 0
        for src_token, score in lexicon_en.items():
            tt = mapping.get(src_token)
            if not tt:
                missing_count += 1
                continue
            # If translator returns same word for cognates, that's ok
            lex_tgt[tt] = float(score)
        # #region agent log
        with open(DEBUG_LOG_PATH, "a", encoding="utf-8") as f:
            f.write(json.dumps({"sessionId": "debug-session", "runId": "run1", "hypothesisId": "A,B,C,D", "location": "translate_lexicon.py:125", "message": "Final lexicon build", "data": {"target": tgt, "lexicon_size": len(lex_tgt), "mapping_size": len(mapping), "missing_mappings": missing_count, "total_en_tokens": len(lexicon_en)}, "timestamp": int(time.time() * 1000)}) + "\n")
        # #endregion

        result[tgt] = lex_tgt

    return result


