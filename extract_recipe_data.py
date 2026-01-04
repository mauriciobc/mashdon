#!/usr/bin/env python3
"""
Extrai dados da receita "Teste recipe" do arquivo algorithmic_timeline_order.log

Uso:
    # Baixar arquivo do dispositivo primeiro:
    adb shell "run-as org.joinmastodon.android cat files/algorithmic_timeline_order.log" > timeline_log.jsonl
    
    # Depois analisar:
    python extract_recipe_data.py timeline_log.jsonl "Teste recipe"
"""

import sys
import json
from collections import defaultdict
from datetime import datetime

def extract_recipe_data(log_file_path, recipe_name):
    """Extrai e analisa dados de uma receita específica do log."""
    
    try:
        with open(log_file_path, 'r', encoding='utf-8') as f:
            lines = f.readlines()
    except FileNotFoundError:
        print(f"❌ Arquivo não encontrado: {log_file_path}")
        print("\nPara baixar o arquivo do dispositivo:")
        print('  adb shell "run-as org.joinmastodon.android cat files/algorithmic_timeline_order.log" > timeline_log.jsonl')
        return
    except Exception as e:
        print(f"❌ Erro ao ler arquivo: {e}")
        return
    
    if not lines:
        print(f"⚠️ Arquivo vazio: {log_file_path}")
        return
    
    # Filtrar entradas da receita
    recipe_entries = []
    for line_num, line in enumerate(lines, 1):
        line = line.strip()
        if not line:
            continue
        
        try:
            entry = json.loads(line)
            recipe_id = entry.get('recipe_id')
            
            # Buscar por nome exato ou parcial
            if recipe_id and recipe_name.lower() in recipe_id.lower():
                recipe_entries.append((line_num, entry))
        except json.JSONDecodeError as e:
            print(f"⚠️ Erro ao parsear linha {line_num}: {e}")
            continue
    
    if not recipe_entries:
        print(f"❌ Nenhuma entrada encontrada para receita contendo '{recipe_name}'")
        print(f"\nReceitas encontradas no log:")
        recipes = set()
        for line in lines:
            try:
                entry = json.loads(line.strip())
                recipe_id = entry.get('recipe_id')
                if recipe_id:
                    recipes.add(recipe_id)
            except:
                pass
        for r in sorted(recipes):
            print(f"  - {r}")
        return
    
    print(f"✅ Encontradas {len(recipe_entries)} entradas para receita '{recipe_name}'\n")
    
    # Análise dos dados
    sessions = defaultdict(list)
    event_types = defaultdict(int)
    post_positions = defaultdict(list)
    post_scores = defaultdict(list)
    
    for line_num, entry in recipe_entries:
        session_id = entry.get('session_id', 'unknown')
        event_type = entry.get('event_type', 'unknown')
        timestamp = entry.get('timestamp', 0)
        posts = entry.get('posts', [])
        
        sessions[session_id].append({
            'line': line_num,
            'event_type': event_type,
            'timestamp': timestamp,
            'post_count': len(posts)
        })
        
        event_types[event_type] += 1
        
        for post in posts:
            post_id = post.get('post_id')
            position = post.get('position')
            score = post.get('score')
            
            if post_id:
                post_positions[post_id].append(position)
                if score is not None:
                    post_scores[post_id].append(score)
    
    # Relatório
    print("=" * 80)
    print(f"RELATÓRIO: Receita '{recipe_name}'")
    print("=" * 80)
    print(f"\n📊 Estatísticas Gerais:")
    print(f"  Total de entradas: {len(recipe_entries)}")
    print(f"  Sessões únicas: {len(sessions)}")
    print(f"  Posts únicos: {len(post_positions)}")
    
    print(f"\n📝 Tipos de Eventos:")
    for event_type, count in sorted(event_types.items()):
        print(f"  {event_type}: {count}")
    
    print(f"\n🔄 Sessões:")
    for session_id, events in sorted(sessions.items())[:10]:  # Top 10
        print(f"\n  Sessão: {session_id[:8]}...")
        for event in events:
            dt = datetime.fromtimestamp(event['timestamp'] / 1000)
            print(f"    {event['event_type']}: {event['post_count']} posts em {dt.strftime('%Y-%m-%d %H:%M:%S')}")
    
    if len(sessions) > 10:
        print(f"\n  ... e mais {len(sessions) - 10} sessões")
    
    print(f"\n📈 Posts mais frequentes (top 10):")
    post_freq = [(post_id, len(positions)) for post_id, positions in post_positions.items()]
    post_freq.sort(key=lambda x: x[1], reverse=True)
    
    for post_id, freq in post_freq[:10]:
        avg_pos = sum(post_positions[post_id]) / len(post_positions[post_id])
        scores = post_scores.get(post_id, [])
        avg_score = sum(scores) / len(scores) if scores else None
        
        print(f"  {post_id[:20]}...: aparece {freq}x, posição média {avg_pos:.1f}", end="")
        if avg_score is not None:
            print(f", score médio {avg_score:.3f}")
        else:
            print()
    
    # Exportar dados completos
    output_file = f"recipe_data_{recipe_name.replace(' ', '_')}.json"
    with open(output_file, 'w', encoding='utf-8') as f:
        json.dump({
            'recipe_name': recipe_name,
            'total_entries': len(recipe_entries),
            'sessions': {sid: events for sid, events in sessions.items()},
            'event_types': dict(event_types),
            'post_positions': {pid: positions for pid, positions in post_positions.items()},
            'post_scores': {pid: scores for pid, scores in post_scores.items()},
            'raw_entries': [entry for _, entry in recipe_entries]
        }, f, indent=2, ensure_ascii=False)
    
    print(f"\n💾 Dados completos exportados para: {output_file}")
    print("=" * 80)

if __name__ == "__main__":
    if len(sys.argv) < 2:
        print("Uso: python extract_recipe_data.py <arquivo_log> [nome_receita]")
        print("\nExemplo:")
        print('  adb shell "run-as org.joinmastodon.android cat files/algorithmic_timeline_order.log" > timeline_log.jsonl')
        print('  python extract_recipe_data.py timeline_log.jsonl "Teste recipe"')
        sys.exit(1)
    
    log_file = sys.argv[1]
    recipe_name = sys.argv[2] if len(sys.argv) > 2 else "Teste recipe"
    
    extract_recipe_data(log_file, recipe_name)
