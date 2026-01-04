#!/usr/bin/env python3
"""
Analisa duplicações de posts no log de timeline order.

Identifica:
- Posts que aparecem múltiplas vezes na mesma sessão
- Posts que aparecem em posições diferentes na mesma sessão
- Padrões de duplicação entre eventos "ordered" e "displayed"
"""

import json
import sys
from collections import defaultdict

def analyze_duplicates(log_file):
    """Analisa duplicações no arquivo de log."""
    
    with open(log_file, 'r', encoding='utf-8') as f:
        lines = f.readlines()
    
    # Agrupar por sessão e receita
    sessions = defaultdict(lambda: {'ordered': None, 'displayed': None, 'recipe_id': None})
    duplicates_found = []
    
    for line_num, line in enumerate(lines, 1):
        line = line.strip()
        if not line:
            continue
        
        try:
            entry = json.loads(line)
            session_id = entry.get('session_id')
            event_type = entry.get('event_type')
            recipe_id = entry.get('recipe_id')
            posts = entry.get('posts', [])
            
            if not session_id or not event_type:
                continue
            
            # Filtrar apenas receitas (não timeline algorítmica)
            if recipe_id is None:
                continue
            
            if session_id not in sessions:
                sessions[session_id]['recipe_id'] = recipe_id
            
            # Armazenar posts por tipo de evento
            if event_type == 'ordered':
                sessions[session_id]['ordered'] = posts
            elif event_type == 'displayed':
                sessions[session_id]['displayed'] = posts
        except json.JSONDecodeError:
            continue
        except Exception as e:
            print(f"Erro ao processar linha {line_num}: {e}", file=sys.stderr)
            continue
    
    print("=" * 80)
    print("ANÁLISE DE DUPLICAÇÕES DE POSTS")
    print("=" * 80)
    print()
    
    # Analisar cada sessão
    total_sessions = 0
    sessions_with_duplicates = 0
    duplicate_details = []
    
    for session_id, data in sessions.items():
        ordered = data['ordered']
        displayed = data['displayed']
        recipe_id = data['recipe_id']
        
        if not ordered or not displayed:
            continue
        
        total_sessions += 1
        
        # Verificar duplicações dentro de "ordered"
        ordered_post_ids = [p.get('post_id') for p in ordered if p.get('post_id')]
        ordered_duplicates = find_duplicates(ordered_post_ids)
        
        # Verificar duplicações dentro de "displayed"
        displayed_post_ids = [p.get('post_id') for p in displayed if p.get('post_id')]
        displayed_duplicates = find_duplicates(displayed_post_ids)
        
        # Verificar diferenças entre ordered e displayed
        ordered_set = set(ordered_post_ids)
        displayed_set = set(displayed_post_ids)
        missing_in_displayed = ordered_set - displayed_set
        extra_in_displayed = displayed_set - ordered_set
        
        if ordered_duplicates or displayed_duplicates or missing_in_displayed or extra_in_displayed:
            sessions_with_duplicates += 1
            
            detail = {
                'session_id': session_id,
                'recipe_id': recipe_id,
                'ordered_count': len(ordered_post_ids),
                'displayed_count': len(displayed_post_ids),
                'ordered_duplicates': ordered_duplicates,
                'displayed_duplicates': displayed_duplicates,
                'missing_in_displayed': list(missing_in_displayed),
                'extra_in_displayed': list(extra_in_displayed),
                'ordered_unique': len(ordered_set),
                'displayed_unique': len(displayed_set)
            }
            duplicate_details.append(detail)
    
    print(f"📊 Estatísticas Gerais:")
    print(f"  Total de sessões analisadas: {total_sessions}")
    print(f"  Sessões com problemas: {sessions_with_duplicates}")
    print(f"  Taxa de problemas: {sessions_with_duplicates/total_sessions*100:.1f}%")
    print()
    
    if not duplicate_details:
        print("✅ Nenhuma duplicação encontrada!")
        return
    
    print("=" * 80)
    print("DETALHES DAS DUPLICAÇÕES")
    print("=" * 80)
    print()
    
    # Agrupar por tipo de problema
    ordered_dup_count = sum(1 for d in duplicate_details if d['ordered_duplicates'])
    displayed_dup_count = sum(1 for d in duplicate_details if d['displayed_duplicates'])
    mismatch_count = sum(1 for d in duplicate_details if d['missing_in_displayed'] or d['extra_in_displayed'])
    
    print(f"🔍 Tipos de Problemas:")
    print(f"  Duplicações em 'ordered': {ordered_dup_count} sessões")
    print(f"  Duplicações em 'displayed': {displayed_dup_count} sessões")
    print(f"  Diferenças ordered vs displayed: {mismatch_count} sessões")
    print()
    
    # Mostrar exemplos detalhados
    print("=" * 80)
    print("EXEMPLOS DETALHADOS (Top 10)")
    print("=" * 80)
    print()
    
    for i, detail in enumerate(duplicate_details[:10], 1):
        print(f"📋 Sessão {i}: {detail['session_id'][:8]}...")
        print(f"   Receita: {detail['recipe_id'][:8]}...")
        print(f"   Ordered: {detail['ordered_count']} posts ({detail['ordered_unique']} únicos)")
        print(f"   Displayed: {detail['displayed_count']} posts ({detail['displayed_unique']} únicos)")
        
        if detail['ordered_duplicates']:
            print(f"   ⚠️ Duplicações em 'ordered':")
            for post_id, count in detail['ordered_duplicates'].items():
                print(f"      - {post_id[:20]}... aparece {count}x")
        
        if detail['displayed_duplicates']:
            print(f"   ⚠️ Duplicações em 'displayed':")
            for post_id, count in detail['displayed_duplicates'].items():
                print(f"      - {post_id[:20]}... aparece {count}x")
        
        if detail['missing_in_displayed']:
            print(f"   ⚠️ Posts em 'ordered' mas não em 'displayed': {len(detail['missing_in_displayed'])}")
            for post_id in detail['missing_in_displayed'][:3]:
                print(f"      - {post_id[:20]}...")
        
        if detail['extra_in_displayed']:
            print(f"   ⚠️ Posts em 'displayed' mas não em 'ordered': {len(detail['extra_in_displayed'])}")
            for post_id in detail['extra_in_displayed'][:3]:
                print(f"      - {post_id[:20]}...")
        
        print()
    
    if len(duplicate_details) > 10:
        print(f"... e mais {len(duplicate_details) - 10} sessões com problemas")
        print()
    
    # Análise de causas prováveis
    print("=" * 80)
    print("ANÁLISE DE CAUSAS PROVÁVEIS")
    print("=" * 80)
    print()
    
    # Verificar se há padrão de posts aparecendo em múltiplas posições
    position_analysis = defaultdict(list)
    for detail in duplicate_details:
        if detail['ordered_duplicates']:
            for post_id in detail['ordered_duplicates'].keys():
                position_analysis[post_id].append(detail['session_id'])
    
    if position_analysis:
        print("🔍 Posts que aparecem duplicados em múltiplas sessões:")
        for post_id, sessions_list in sorted(position_analysis.items(), key=lambda x: len(x[1]), reverse=True)[:5]:
            print(f"   {post_id[:20]}...: {len(sessions_list)} sessões")
        print()
    
    # Verificar se há diferença sistemática entre ordered e displayed
    size_diffs = [d['displayed_count'] - d['ordered_count'] for d in duplicate_details]
    if size_diffs:
        avg_diff = sum(size_diffs) / len(size_diffs)
        print(f"📊 Diferença média entre 'ordered' e 'displayed': {avg_diff:.2f} posts")
        if avg_diff > 0:
            print("   ⚠️ 'displayed' tem mais posts que 'ordered' (possível adição de posts)")
        elif avg_diff < 0:
            print("   ⚠️ 'displayed' tem menos posts que 'ordered' (possível filtro/remoção)")
        print()
    
    print("=" * 80)
    print("RECOMENDAÇÕES")
    print("=" * 80)
    print()
    
    if ordered_dup_count > 0:
        print("1. ⚠️ Duplicações em 'ordered':")
        print("   - Verificar lógica de deduplicação no FeedEngineImpl")
        print("   - Verificar se posts são adicionados múltiplas vezes antes de ordenar")
        print()
    
    if displayed_dup_count > 0:
        print("2. ⚠️ Duplicações em 'displayed':")
        print("   - Verificar lógica de merge no FeedChefTimelineFragment")
        print("   - Verificar se há múltiplas fontes adicionando os mesmos posts")
        print()
    
    if mismatch_count > 0:
        print("3. ⚠️ Diferenças entre 'ordered' e 'displayed':")
        print("   - Verificar se há filtros aplicados após ordenação")
        print("   - Verificar se há posts adicionados/removidos entre ordenação e display")
        print("   - Verificar lógica de paginação")
        print()

def find_duplicates(post_ids):
    """Encontra IDs que aparecem múltiplas vezes."""
    counts = defaultdict(int)
    for post_id in post_ids:
        if post_id:
            counts[post_id] += 1
    
    # Retornar apenas os que aparecem mais de uma vez
    return {post_id: count for post_id, count in counts.items() if count > 1}

if __name__ == "__main__":
    if len(sys.argv) < 2:
        print("Uso: python analyze_duplicates.py <arquivo_log.jsonl>")
        sys.exit(1)
    
    analyze_duplicates(sys.argv[1])
