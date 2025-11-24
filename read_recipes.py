#!/usr/bin/env python3
"""
Script para ler receitas do Feed Chef do emulador Android
Uso: python3 read_recipes.py [account_id]
"""

import sys
import subprocess
import xml.etree.ElementTree as ET
import json
import html
from pathlib import Path

PACKAGE_NAME = "org.joinmastodon.android.moshinda.debug"

def run_adb_command(command):
    """Executa um comando adb e retorna o resultado"""
    try:
        result = subprocess.run(
            command,
            shell=True,
            capture_output=True,
            text=True,
            check=True
        )
        return result.stdout.strip()
    except subprocess.CalledProcessError as e:
        return None

def check_device():
    """Verifica se há um dispositivo conectado"""
    output = run_adb_command("adb devices")
    if not output:
        return False
    
    lines = output.split('\n')[1:]  # Pula a linha "List of devices"
    devices = [line for line in lines if line.strip() and 'device' in line]
    return len(devices) > 0

def list_all_recipes():
    """Lista todos os arquivos de receitas encontrados"""
    # Lista todos os arquivos de shared_prefs e filtra os de receitas
    command = f'adb shell "run-as {PACKAGE_NAME} ls /data/data/{PACKAGE_NAME}/shared_prefs/ 2>/dev/null"'
    output = run_adb_command(command)
    
    if not output:
        return []
    
    # Filtra apenas arquivos que terminam com _feed_recipes.xml
    files = [f.strip() for f in output.split('\n') if f.strip() and f.strip().endswith('_feed_recipes.xml')]
    account_ids = []
    
    for file in files:
        # Remove a extensão .xml e o sufixo _feed_recipes
        filename = file.replace('_feed_recipes.xml', '')
        account_ids.append(filename)
    
    return account_ids

def read_recipes(account_id):
    """Lê as receitas de um account_id específico"""
    prefs_file = f"{account_id}_feed_recipes.xml"
    prefs_path = f"/data/data/{PACKAGE_NAME}/shared_prefs/{prefs_file}"
    
    command = f'adb shell "run-as {PACKAGE_NAME} cat {prefs_path} 2>/dev/null"'
    xml_content = run_adb_command(command)
    
    if not xml_content:
        return None
    
    try:
        # Parse do XML
        root = ET.fromstring(xml_content)
        
        # Procura o elemento <string name="recipes">
        for string_elem in root.findall('.//string[@name="recipes"]'):
            json_str = string_elem.text
            if json_str:
                # Decodifica entidades XML/HTML
                json_str = html.unescape(json_str)
                # Parse do JSON
                recipes = json.loads(json_str)
                return recipes
        
        return None
    except (ET.ParseError, json.JSONDecodeError) as e:
        print(f"❌ Erro ao processar dados: {e}", file=sys.stderr)
        return None

def format_recipe_summary(recipe):
    """Formata um resumo de uma receita"""
    meta = recipe.get('meta', {})
    name = meta.get('name', 'Sem nome')
    icon = meta.get('icon', '📝')
    recipe_id = recipe.get('id', 'N/A')
    
    pantry = recipe.get('pantry', {})
    scope = pantry.get('scope', 'N/A')
    hashtags = pantry.get('hashtags_include', [])
    
    return {
        'id': recipe_id,
        'name': name,
        'icon': icon,
        'scope': scope,
        'hashtags': hashtags
    }

def main():
    if not check_device():
        print("❌ Nenhum dispositivo/emulador conectado!")
        print("   Certifique-se de que o emulador está rodando e o adb está funcionando.")
        sys.exit(1)
    
    account_id = sys.argv[1] if len(sys.argv) > 1 else None
    
    if not account_id:
        print("📋 Procurando todas as receitas salvas...")
        print()
        
        account_ids = list_all_recipes()
        
        if not account_ids:
            print("❌ Nenhuma receita encontrada!")
            print("   Certifique-se de que você já criou pelo menos uma receita no app.")
            sys.exit(1)
        
        print("📦 Contas com receitas encontradas:")
        for acc_id in account_ids:
            print(f"   - Account ID: {acc_id}")
        
        print()
        print("💡 Para ler receitas de uma conta específica, use:")
        print(f"   python3 {sys.argv[0]} <account_id>")
        print()
        print("   Exemplo: python3 read_recipes.py 1234567890123456789")
        sys.exit(0)
    
    print(f"📖 Lendo receitas para Account ID: {account_id}")
    print()
    
    recipes = read_recipes(account_id)
    
    if recipes is None:
        print("❌ Não foi possível ler as receitas!")
        print("   Possíveis causas:")
        print(f"   - Account ID incorreto: {account_id}")
        print("   - Nenhuma receita foi criada ainda")
        print("   - Problemas de permissão")
        sys.exit(1)
    
    if not recipes or len(recipes) == 0:
        print(f"⚠️  Nenhuma receita encontrada para Account ID: {account_id}")
        sys.exit(0)
    
    # Salva em arquivo JSON
    output_file = f"recipes_{account_id}.json"
    with open(output_file, 'w', encoding='utf-8') as f:
        json.dump(recipes, f, indent=2, ensure_ascii=False)
    
    print(f"💾 Receitas salvas em: {output_file}")
    print()
    print(f"📊 Total de receitas: {len(recipes)}")
    print()
    print("📋 Lista de receitas:")
    print()
    
    for i, recipe in enumerate(recipes, 1):
        summary = format_recipe_summary(recipe)
        print(f"   {i}. {summary['icon']} {summary['name']}")
        print(f"      ID: {summary['id']}")
        print(f"      Scope: {summary['scope']}")
        if summary['hashtags']:
            print(f"      Hashtags: {', '.join(summary['hashtags'])}")
        print()
    
    print("=" * 60)
    print("📄 JSON completo:")
    print("=" * 60)
    print(json.dumps(recipes, indent=2, ensure_ascii=False))
    
    print()
    print("💡 Dicas:")
    print(f"   - Ver receita específica: jq '.[0]' {output_file}")
    print(f"   - Filtrar por nome: jq '.[] | select(.meta.name == \"Nome\")' {output_file}")

if __name__ == "__main__":
    main()

