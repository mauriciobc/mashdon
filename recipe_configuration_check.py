#!/usr/bin/env python3
"""
Verifica se uma receita tem a configuração correta para testar
freshness, sentiment e trend ranking.
"""

import json
import sys
from decode_recipe_link import decode_recipe_link

def check_recipe_configuration(recipe):
    """Verifica a configuração da receita."""
    results = {
        'recipe_id': recipe.get('id', 'N/A'),
        'recipe_name': recipe.get('meta', {}).get('name', 'N/A'),
        'checks': {
            'freshness': {'present': False, 'config': None, 'status': '❌'},
            'sentiment': {'present': False, 'config': None, 'status': '❌'},
            'trend': {'present': False, 'config': None, 'status': '❌'}
        },
        'issues': [],
        'recommendations': []
    }
    
    kitchen = recipe.get('kitchen', {})
    modifiers = kitchen.get('modifiers', [])
    
    # Verificar Freshness
    for mod in modifiers:
        if mod.get('type') == 'freshness':
            results['checks']['freshness']['present'] = True
            results['checks']['freshness']['config'] = mod
            decay = mod.get('decay_minutes')
            if decay and decay > 0:
                results['checks']['freshness']['status'] = '✅'
            else:
                results['checks']['freshness']['status'] = '⚠️'
                results['issues'].append('Freshness configurado mas decay_minutes inválido ou zero')
            break
    
    # Verificar Sentiment Boost
    for mod in modifiers:
        if mod.get('type') == 'sentiment_boost':
            results['checks']['sentiment']['present'] = True
            results['checks']['sentiment']['config'] = mod
            boost = mod.get('sentiment_boost')
            if boost is not None and boost > 0:
                results['checks']['sentiment']['status'] = '✅'
            else:
                results['checks']['sentiment']['status'] = '⚠️'
                results['issues'].append('Sentiment boost configurado mas valor inválido ou zero')
            break
    
    # Verificar Trend
    for mod in modifiers:
        if mod.get('type') == 'trending':
            results['checks']['trend']['present'] = True
            results['checks']['trend']['config'] = mod
            time_window = mod.get('time_window_hours')
            threshold = mod.get('growth_threshold')
            if time_window and time_window > 0:
                results['checks']['trend']['status'] = '✅'
            elif threshold is not None:
                results['checks']['trend']['status'] = '✅'
            else:
                results['checks']['trend']['status'] = '⚠️'
                results['issues'].append('Trend configurado mas parâmetros inválidos')
            break
    
    # Gerar recomendações
    if not results['checks']['freshness']['present']:
        results['recommendations'].append({
            'type': 'freshness',
            'action': 'Adicionar modificador de freshness',
            'config': {
                'type': 'freshness',
                'decay_minutes': 360
            }
        })
    
    if not results['checks']['sentiment']['present']:
        results['recommendations'].append({
            'type': 'sentiment',
            'action': 'Adicionar modificador de sentiment boost',
            'config': {
                'type': 'sentiment_boost',
                'sentiment_boost': 0.2
            }
        })
    
    if not results['checks']['trend']['present']:
        results['recommendations'].append({
            'type': 'trend',
            'action': 'Adicionar modificador de trending',
            'config': {
                'type': 'trending',
                'time_window_hours': 24,
                'growth_threshold': 0.3
            }
        })
    
    return results

def print_report(results):
    """Imprime relatório formatado."""
    print("=" * 80)
    print("🔍 VERIFICAÇÃO DE CONFIGURAÇÃO DA RECEITA")
    print("=" * 80)
    print()
    print(f"📝 Receita: {results['recipe_name']}")
    print(f"🆔 ID: {results['recipe_id']}")
    print()
    print("-" * 80)
    print("STATUS DOS MODIFICADORES")
    print("-" * 80)
    print()
    
    # Freshness
    fresh = results['checks']['freshness']
    print(f"{fresh['status']} Freshness:")
    if fresh['present']:
        config = fresh['config']
        print(f"   ✅ Configurado")
        print(f"   📊 Decay Minutes: {config.get('decay_minutes', 'N/A')}")
    else:
        print(f"   ❌ Não configurado")
    print()
    
    # Sentiment
    sent = results['checks']['sentiment']
    print(f"{sent['status']} Sentiment Boost:")
    if sent['present']:
        config = sent['config']
        print(f"   ✅ Configurado")
        print(f"   📊 Boost Value: {config.get('sentiment_boost', 'N/A')}")
    else:
        print(f"   ❌ Não configurado")
    print()
    
    # Trend
    trend = results['checks']['trend']
    print(f"{trend['status']} Trend (Trending):")
    if trend['present']:
        config = trend['config']
        print(f"   ✅ Configurado")
        print(f"   📊 Time Window: {config.get('time_window_hours', 'N/A')} horas")
        print(f"   📊 Growth Threshold: {config.get('growth_threshold', 'N/A')}")
    else:
        print(f"   ❌ Não configurado")
    print()
    
    # Resumo
    all_present = all([
        results['checks']['freshness']['present'],
        results['checks']['sentiment']['present'],
        results['checks']['trend']['present']
    ])
    
    print("-" * 80)
    print("RESUMO")
    print("-" * 80)
    
    if all_present:
        print("✅ A receita está configurada para testar todos os três modificadores!")
    else:
        missing = []
        if not results['checks']['freshness']['present']:
            missing.append('Freshness')
        if not results['checks']['sentiment']['present']:
            missing.append('Sentiment Boost')
        if not results['checks']['trend']['present']:
            missing.append('Trend')
        
        print(f"⚠️  A receita está faltando: {', '.join(missing)}")
        print()
        print("RECOMENDAÇÕES:")
        for rec in results['recommendations']:
            print(f"   • {rec['action']}")
            print(f"     Config: {json.dumps(rec['config'], indent=6)}")
    
    if results['issues']:
        print()
        print("⚠️  PROBLEMAS DETECTADOS:")
        for issue in results['issues']:
            print(f"   • {issue}")
    
    print()
    print("=" * 80)

def main():
    if len(sys.argv) < 2:
        print("❌ Uso: python3 recipe_configuration_check.py <link_ou_base64>")
        sys.exit(1)
    
    link_or_base64 = sys.argv[1]
    
    recipe, error = decode_recipe_link(link_or_base64)
    
    if error:
        print(f"❌ Erro ao decodificar: {error}")
        sys.exit(1)
    
    if not recipe:
        print("❌ Não foi possível decodificar a receita")
        sys.exit(1)
    
    results = check_recipe_configuration(recipe)
    print_report(results)
    
    # Retornar código de saída baseado no status
    all_present = all([
        results['checks']['freshness']['present'],
        results['checks']['sentiment']['present'],
        results['checks']['trend']['present']
    ])
    
    return 0 if all_present else 1

if __name__ == "__main__":
    sys.exit(main())

