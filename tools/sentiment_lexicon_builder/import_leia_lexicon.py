#!/usr/bin/env python3
"""
Script para importar e converter o léxico LeIA (PT-BR) para o formato JSON do Moshidon.

Fonte: https://github.com/rafjaa/LeIA
Licença: MIT

Este script:
1. Lê o léxico vader_lexicon_ptbr.txt (7.458 palavras com scores)
2. Lê os boosters (intensificadores)
3. Lê os negadores
4. Lê os emojis (converte descrições para scores)
5. Mescla com o sentiment_words.json existente
6. Gera um novo arquivo JSON atualizado
"""

import json
import os
import sys
import re
from pathlib import Path
from collections import defaultdict
from typing import Dict, Any, Tuple

# Diretórios
SCRIPT_DIR = Path(__file__).parent
LEIA_DIR = SCRIPT_DIR / "leia_import"
PROJECT_ROOT = SCRIPT_DIR.parent.parent
SENTIMENT_JSON_PATH = PROJECT_ROOT / "mastodon" / "src" / "main" / "res" / "raw" / "sentiment_words.json"
OUTPUT_PATH = SCRIPT_DIR / "sentiment_words_merged.json"

# Constantes VADER
B_INCR = 0.293
B_DECR = -0.293
DEFAULT_NEGATION_FACTOR = 0.74


def load_leia_lexicon(filepath: Path) -> Dict[str, float]:
    """
    Carrega o léxico principal do LeIA.
    Formato: palavra\tscore\tstd_dev\t[votes]
    
    Lida com duplicatas pegando a primeira ocorrência (ou média se preferir).
    """
    lexicon = {}
    duplicates = defaultdict(list)
    
    with open(filepath, 'r', encoding='utf-8') as f:
        for line_num, line in enumerate(f, 1):
            line = line.strip()
            if not line:
                continue
            
            parts = line.split('\t')
            if len(parts) < 2:
                print(f"  [WARN] Linha {line_num} mal formatada: {line[:50]}...")
                continue
            
            word = parts[0].strip().lower()
            try:
                score = float(parts[1])
            except ValueError:
                print(f"  [WARN] Score inválido na linha {line_num}: {parts[1]}")
                continue
            
            # Normalizar: remover acentos para matching mais robusto
            # Mas manter original também
            if word in lexicon:
                duplicates[word].append(score)
            else:
                lexicon[word] = score
                duplicates[word].append(score)
    
    # Para duplicatas, usar média
    for word, scores in duplicates.items():
        if len(scores) > 1:
            lexicon[word] = sum(scores) / len(scores)
    
    print(f"  Carregadas {len(lexicon)} palavras únicas do léxico")
    print(f"  {sum(1 for s in lexicon.values() if s > 0)} positivas, {sum(1 for s in lexicon.values() if s < 0)} negativas")
    
    return lexicon


def load_boosters(filepath: Path) -> Dict[str, float]:
    """
    Carrega intensificadores (boosters/dampeners).
    Formato: palavra INCR/DECR
    """
    boosters = {}
    
    with open(filepath, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            
            parts = line.rsplit(' ', 1)
            if len(parts) != 2:
                continue
            
            word = parts[0].strip().lower()
            modifier = parts[1].strip().upper()
            
            if modifier == 'INCR':
                boosters[word] = B_INCR
            elif modifier == 'DECR':
                boosters[word] = B_DECR
    
    print(f"  Carregados {len(boosters)} boosters ({sum(1 for v in boosters.values() if v > 0)} INCR, {sum(1 for v in boosters.values() if v < 0)} DECR)")
    return boosters


def load_negators(filepath: Path) -> Dict[str, float]:
    """
    Carrega palavras de negação.
    Formato: uma expressão por linha
    """
    negators = {}
    
    with open(filepath, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip().lower()
            if line:
                negators[line] = DEFAULT_NEGATION_FACTOR
    
    print(f"  Carregados {len(negators)} negadores")
    return negators


def load_emoji_lexicon(filepath: Path, main_lexicon: Dict[str, float]) -> Dict[str, float]:
    """
    Carrega emojis e suas descrições, convertendo para scores.
    Formato: emoji\tdescrição
    
    Estratégia: usar palavras da descrição para calcular score do emoji.
    """
    emoji_scores = {}
    
    # Palavras-chave para score rápido de emojis
    positive_keywords = {
        'sorridente': 2.5, 'sorrindo': 2.5, 'feliz': 2.8, 'alegria': 2.8,
        'amor': 3.2, 'coração': 2.5, 'beijo': 2.2, 'abraço': 2.5,
        'rindo': 2.5, 'rir': 2.5, 'legal': 1.8, 'festa': 2.0,
        'estrela': 1.5, 'sol': 1.5, 'arco-íris': 2.0, 'presente': 2.0,
        'vitória': 2.5, 'sucesso': 2.5, 'positivo': 2.0, 'ok': 1.0,
        'palmas': 2.2, 'aplausos': 2.2, 'fofo': 2.2, 'bonito': 1.8,
        'lindo': 2.5, 'maravilhoso': 3.0, 'incrível': 3.0,
    }
    
    negative_keywords = {
        'triste': -2.2, 'chorando': -2.5, 'lágrima': -2.0, 'raiva': -2.8,
        'bravo': -2.5, 'irritado': -2.2, 'assustado': -2.0, 'medo': -2.5,
        'nojo': -3.0, 'vômito': -3.0, 'doente': -2.0, 'morto': -3.0,
        'diabo': -2.5, 'caveira': -2.0, 'bomba': -2.5, 'fogo': -1.5,
        'zangado': -2.5, 'nervoso': -2.0, 'frustrado': -2.0,
        'decepcionado': -2.2, 'confuso': -1.0, 'preocupado': -1.5,
    }
    
    with open(filepath, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if not line or '\t' not in line:
                continue
            
            parts = line.split('\t', 1)
            if len(parts) != 2:
                continue
            
            emoji = parts[0].strip()
            description = parts[1].strip().lower()
            
            # Calcular score baseado nas palavras da descrição
            score = 0.0
            word_count = 0
            
            for word in description.split():
                word = word.strip()
                if word in positive_keywords:
                    score += positive_keywords[word]
                    word_count += 1
                elif word in negative_keywords:
                    score += negative_keywords[word]
                    word_count += 1
                elif word in main_lexicon:
                    score += main_lexicon[word]
                    word_count += 1
            
            if word_count > 0:
                # Média ponderada, mas com boost se houver múltiplas palavras sentimentais
                final_score = score / word_count
                # Clamp para range VADER
                final_score = max(-4.0, min(4.0, final_score))
                if abs(final_score) >= 0.5:  # Só incluir se tiver score significativo
                    emoji_scores[emoji] = round(final_score, 2)
    
    print(f"  Carregados {len(emoji_scores)} emojis com scores")
    print(f"  {sum(1 for s in emoji_scores.values() if s > 0)} positivos, {sum(1 for s in emoji_scores.values() if s < 0)} negativos")
    
    return emoji_scores


def load_existing_json(filepath: Path) -> Dict[str, Any]:
    """Carrega o JSON existente do Moshidon."""
    with open(filepath, 'r', encoding='utf-8') as f:
        return json.load(f)


def remove_accents(text: str) -> str:
    """Remove acentos de uma string para normalização."""
    import unicodedata
    nfkd = unicodedata.normalize('NFKD', text)
    return ''.join(c for c in nfkd if not unicodedata.combining(c))


def merge_lexicons(existing: Dict[str, Any], 
                   leia_lexicon: Dict[str, float],
                   leia_boosters: Dict[str, float],
                   leia_negators: Dict[str, float],
                   leia_emojis: Dict[str, float]) -> Dict[str, Any]:
    """
    Mescla o léxico LeIA com o existente.
    Estratégia: LeIA tem prioridade para PT, mantém outros idiomas intactos.
    """
    result = json.loads(json.dumps(existing))  # Deep copy
    
    # Atualizar metadata
    result["_metadata"]["notes"] = (
        "Merged with LeIA lexicon (https://github.com/rafjaa/LeIA). "
        "PT-BR uses LeIA's 7000+ word lexicon. "
        "Other languages use original Moshidon lexicon."
    )
    result["_metadata"]["last_updated"] = "2026-01-10"
    result["_metadata"]["leia_version"] = "master (2021)"
    
    # Guardar léxico PT original para referência
    original_pt_count = len(result.get("pt", {}).get("lexicon", {}))
    
    # Criar novo léxico PT mesclado
    # Começar com LeIA (maior cobertura)
    merged_lexicon = dict(leia_lexicon)
    
    # Adicionar palavras do Moshidon que não existem no LeIA
    # (especialmente gírias modernas, termos de tech, etc.)
    existing_pt_lexicon = result.get("pt", {}).get("lexicon", {})
    for word, score in existing_pt_lexicon.items():
        word_lower = word.lower()
        # Só adicionar se não existir no LeIA
        if word_lower not in merged_lexicon:
            merged_lexicon[word_lower] = score
    
    # Mesclar boosters
    merged_boosters = dict(leia_boosters)
    existing_boosters = result.get("pt", {}).get("boosters", {})
    for word, value in existing_boosters.items():
        if word.lower() not in merged_boosters:
            merged_boosters[word.lower()] = value
    
    # Mesclar negators
    merged_negators = dict(leia_negators)
    existing_negators = result.get("pt", {}).get("negators", {})
    for word, value in existing_negators.items():
        if word.lower() not in merged_negators:
            merged_negators[word.lower()] = value
    
    # Mesclar emojis
    merged_emojis = dict(leia_emojis)
    existing_emojis = result.get("pt", {}).get("emojis", {})
    for emoji, score in existing_emojis.items():
        if emoji not in merged_emojis:
            merged_emojis[emoji] = score
    
    # Manter contrast tokens existentes
    existing_contrast = result.get("pt", {}).get("contrast", [])
    # Adicionar conjunções do LeIA
    leia_contrast = ["mas", "entretanto", "todavia", "porem", "porém", "contudo", "no entanto"]
    merged_contrast = list(set(existing_contrast + leia_contrast))
    
    # Atualizar seção PT
    result["pt"] = {
        "lexicon": dict(sorted(merged_lexicon.items())),
        "boosters": dict(sorted(merged_boosters.items())),
        "negators": dict(sorted(merged_negators.items())),
        "emojis": dict(sorted(merged_emojis.items())),
        "contrast": sorted(merged_contrast)
    }
    
    print(f"\n📊 Resultado da mesclagem PT-BR:")
    print(f"  Léxico: {original_pt_count} → {len(merged_lexicon)} palavras (+{len(merged_lexicon) - original_pt_count})")
    print(f"  Boosters: {len(existing_boosters)} → {len(merged_boosters)}")
    print(f"  Negators: {len(existing_negators)} → {len(merged_negators)}")
    print(f"  Emojis: {len(existing_emojis)} → {len(merged_emojis)}")
    print(f"  Contrast: {len(existing_contrast)} → {len(merged_contrast)}")
    
    return result


def main():
    print("=" * 60)
    print("🇧🇷 Importador de Léxico LeIA para Moshidon")
    print("=" * 60)
    
    # Verificar arquivos
    print("\n📁 Verificando arquivos...")
    
    lexicon_file = LEIA_DIR / "vader_lexicon_ptbr.txt"
    booster_file = LEIA_DIR / "booster.txt"
    negate_file = LEIA_DIR / "negate.txt"
    emoji_file = LEIA_DIR / "emoji_utf8_lexicon_ptbr.txt"
    
    for f in [lexicon_file, booster_file, negate_file, emoji_file]:
        if not f.exists():
            print(f"  ❌ Arquivo não encontrado: {f}")
            sys.exit(1)
        print(f"  ✅ {f.name}")
    
    if not SENTIMENT_JSON_PATH.exists():
        print(f"  ❌ sentiment_words.json não encontrado: {SENTIMENT_JSON_PATH}")
        sys.exit(1)
    print(f"  ✅ sentiment_words.json")
    
    # Carregar dados
    print("\n📖 Carregando léxicos LeIA...")
    
    print("\n  [1/4] Léxico principal...")
    leia_lexicon = load_leia_lexicon(lexicon_file)
    
    print("\n  [2/4] Boosters...")
    leia_boosters = load_boosters(booster_file)
    
    print("\n  [3/4] Negadores...")
    leia_negators = load_negators(negate_file)
    
    print("\n  [4/4] Emojis...")
    leia_emojis = load_emoji_lexicon(emoji_file, leia_lexicon)
    
    # Carregar JSON existente
    print("\n📖 Carregando sentiment_words.json existente...")
    existing_data = load_existing_json(SENTIMENT_JSON_PATH)
    print(f"  Idiomas: {existing_data['_metadata'].get('languages', [])}")
    
    # Mesclar
    print("\n🔀 Mesclando léxicos...")
    merged_data = merge_lexicons(
        existing_data,
        leia_lexicon,
        leia_boosters,
        leia_negators,
        leia_emojis
    )
    
    # Salvar resultado
    print(f"\n💾 Salvando resultado em {OUTPUT_PATH}...")
    with open(OUTPUT_PATH, 'w', encoding='utf-8') as f:
        json.dump(merged_data, f, ensure_ascii=False, indent=2)
    
    # Criar backup FORA da pasta de recursos Android (evita erro de build)
    backup_path = SCRIPT_DIR / "sentiment_words_backup.json"
    print(f"💾 Criando backup em {backup_path}...")
    with open(backup_path, 'w', encoding='utf-8') as f:
        json.dump(existing_data, f, ensure_ascii=False, indent=2)
    
    print(f"💾 Atualizando {SENTIMENT_JSON_PATH}...")
    with open(SENTIMENT_JSON_PATH, 'w', encoding='utf-8') as f:
        json.dump(merged_data, f, ensure_ascii=False, indent=2)
    
    print("\n" + "=" * 60)
    print("✅ Importação concluída com sucesso!")
    print("=" * 60)
    
    # Estatísticas finais
    pt_data = merged_data.get("pt", {})
    print(f"\n📊 Estatísticas finais PT-BR:")
    print(f"  • Léxico: {len(pt_data.get('lexicon', {}))} palavras")
    print(f"  • Boosters: {len(pt_data.get('boosters', {}))} termos")
    print(f"  • Negadores: {len(pt_data.get('negators', {}))} expressões")
    print(f"  • Emojis: {len(pt_data.get('emojis', {}))} emojis")
    print(f"  • Contraste: {len(pt_data.get('contrast', []))} conjunções")


if __name__ == "__main__":
    main()
