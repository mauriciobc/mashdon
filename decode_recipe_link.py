#!/usr/bin/env python3
"""
Script para decodificar links de compartilhamento de receitas do Feed Chef
Uso: python3 decode_recipe_link.py <link>
   ou: python3 decode_recipe_link.py <base64_string>
"""

import sys
import base64
import json
import urllib.parse
from urllib.parse import urlparse, parse_qs

def decode_recipe_link(link_or_base64):
    """Decodifica um link de receita ou string base64"""
    
    # Se começa com moshidon://, é um deep link
    if link_or_base64.startswith('moshidon://'):
        parsed = urlparse(link_or_base64)
        params = parse_qs(parsed.query)
        
        if 'recipe' not in params:
            return None, "Link não contém parâmetro 'recipe'"
        
        base64_str = params['recipe'][0]
    else:
        # Assume que é base64 direto
        base64_str = link_or_base64
    
    try:
        # Adiciona padding se necessário (base64 precisa de múltiplos de 4)
        missing_padding = len(base64_str) % 4
        if missing_padding:
            base64_str += '=' * (4 - missing_padding)
        
        # Decodifica base64 (pode ser base64 padrão ou urlsafe)
        try:
            decoded_bytes = base64.urlsafe_b64decode(base64_str)
        except (ValueError, TypeError) as e:
            # Fallback para base64 padrão se urlsafe falhar
            try:
                decoded_bytes = base64.b64decode(base64_str)
            except (ValueError, TypeError):
                raise ValueError(f"Erro ao decodificar base64: {e}")
        except (KeyboardInterrupt, SystemExit):
            # Permite que exceções de sistema sejam propagadas
            raise
        
        json_str = decoded_bytes.decode('utf-8')
        
        # Parse do JSON
        recipe = json.loads(json_str)
        return recipe, None
    except Exception as e:
        return None, f"Erro ao decodificar: {e}"

def format_recipe(recipe):
    """Formata uma receita para exibição"""
    meta = recipe.get('meta', {})
    name = meta.get('name', 'Sem nome')
    recipe_id = recipe.get('id', 'N/A')
    
    pantry = recipe.get('pantry', {})
    scope = pantry.get('scope', 'N/A')
    hashtags_include = pantry.get('hashtags_include', [])
    hashtags_exclude = pantry.get('hashtags_exclude', [])
    
    diet = recipe.get('diet', {})
    hard_filters = diet.get('hard_filters', {})
    keyword_blocklist = diet.get('keyword_blocklist', [])
    
    kitchen = recipe.get('kitchen', {})
    base_sort = kitchen.get('base_sort', 'N/A')
    modifiers = kitchen.get('modifiers', [])
    
    print("=" * 70)
    print(f"📝 Receita: {name}")
    print(f"🆔 ID: {recipe_id}")
    print("=" * 70)
    print()
    
    print("📦 PANTRY (Fonte de Dados):")
    print(f"   Scope: {scope}")
    if hashtags_include:
        print(f"   Hashtags incluídas: {', '.join(hashtags_include)}")
    if hashtags_exclude:
        print(f"   Hashtags excluídas: {', '.join(hashtags_exclude)}")
    print(f"   Estratégia de busca: {pantry.get('fetch_strategy', 'N/A')}")
    print()
    
    print("🥗 DIET (Filtros Rígidos):")
    print(f"   Deve ter alt text: {hard_filters.get('must_have_alt_text', False)}")
    print(f"   Deve ter mídia: {hard_filters.get('must_have_media', False)}")
    print(f"   Sem mídia sensível: {hard_filters.get('no_sensitive_media', False)}")
    print(f"   Tamanho mínimo de conteúdo: {hard_filters.get('min_content_length', 0)}")
    if keyword_blocklist:
        print(f"   Palavras bloqueadas: {', '.join(keyword_blocklist)}")
    else:
        print("   Palavras bloqueadas: nenhuma")
    print()
    
    print("🍳 KITCHEN (Processamento):")
    print(f"   Ordenação base: {base_sort}")
    if modifiers:
        print("   Modificadores:")
        for mod in modifiers:
            mod_type = mod.get('type', 'N/A')
            if mod_type == 'heat':
                threshold = mod.get('percentile_threshold', 'N/A')
                print(f"      - Heat: threshold {threshold}%")
            elif mod_type == 'freshness':
                decay = mod.get('decay_minutes', 'N/A')
                print(f"      - Freshness: decay após {decay} minutos")
            elif mod_type == 'connection':
                bonus = mod.get('bonus_score', 'N/A')
                print(f"      - Connection: bônus de {bonus} pontos")
            else:
                print(f"      - {mod_type}: {mod}")
    else:
        print("   Modificadores: nenhum")
    print()

def main():
    if len(sys.argv) < 2:
        print("❌ Uso: python3 decode_recipe_link.py <link_ou_base64>")
        print()
        print("Exemplos:")
        print("  python3 decode_recipe_link.py 'moshidon://feedchef?recipe=...'")
        print("  python3 decode_recipe_link.py 'eyJkaWV0Ijp7...'")
        sys.exit(1)
    
    link_or_base64 = sys.argv[1]
    
    recipe, error = decode_recipe_link(link_or_base64)
    
    if error:
        print(f"❌ Erro: {error}")
        sys.exit(1)
    
    if not recipe:
        print("❌ Não foi possível decodificar a receita")
        sys.exit(1)
    
    # Exibe formato legível
    format_recipe(recipe)
    
    # Salva em arquivo JSON
    output_file = f"recipe_{recipe.get('id', 'unknown')}.json"
    with open(output_file, 'w', encoding='utf-8') as f:
        json.dump(recipe, f, indent=2, ensure_ascii=False)
    
    print("=" * 70)
    print("📄 JSON completo:")
    print("=" * 70)
    print(json.dumps(recipe, indent=2, ensure_ascii=False))
    print()
    print(f"💾 Receita salva em: {output_file}")

if __name__ == "__main__":
    main()

