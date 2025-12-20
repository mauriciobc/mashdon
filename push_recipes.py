#!/usr/bin/env python3
"""
Script para enviar receitas do Feed Chef para o emulador/dispositivo Android
Uso: python3 push_recipes.py <account_id> <recipe_file.json>
"""

import sys
import subprocess
import xml.etree.ElementTree as ET
import json
import html
import tempfile
import os
from pathlib import Path

PACKAGE_NAME = "org.joinmastodon.android.moshinda.debug"

def run_adb_command(command, check=True):
    """Executa um comando adb e retorna o resultado"""
    try:
        result = subprocess.run(
            command,
            shell=True,
            capture_output=True,
            text=True,
            check=check
        )
        return result.stdout.strip(), result.returncode == 0
    except subprocess.CalledProcessError as e:
        return e.stderr.strip(), False

def check_device():
    """Verifica se há um dispositivo conectado"""
    output, success = run_adb_command("adb devices")
    if not success or not output:
        return False
    
    lines = output.split('\n')[1:]
    devices = [line for line in lines if line.strip() and 'device' in line]
    return len(devices) > 0

def list_accounts():
    """Lista todos os account IDs com receitas"""
    command = f'adb shell "run-as {PACKAGE_NAME} ls /data/data/{PACKAGE_NAME}/shared_prefs/ 2>/dev/null"'
    output, success = run_adb_command(command)
    
    if not success or not output:
        return []
    
    files = [f.strip() for f in output.split('\n') if f.strip() and f.strip().endswith('_feed_recipes.xml')]
    account_ids = [f.replace('_feed_recipes.xml', '') for f in files]
    
    return account_ids

def read_existing_recipes(account_id):
    """Lê as receitas existentes de um account_id"""
    prefs_file = f"{account_id}_feed_recipes.xml"
    prefs_path = f"/data/data/{PACKAGE_NAME}/shared_prefs/{prefs_file}"
    
    command = f'adb shell "run-as {PACKAGE_NAME} cat {prefs_path} 2>/dev/null"'
    xml_content, success = run_adb_command(command, check=False)
    
    if not success or not xml_content:
        return []
    
    try:
        root = ET.fromstring(xml_content)
        
        for string_elem in root.findall('.//string[@name="recipes"]'):
            json_str = string_elem.text
            if json_str:
                json_str = html.unescape(json_str)
                return json.loads(json_str)
        
        return []
    except (ET.ParseError, json.JSONDecodeError):
        return []

def create_prefs_xml(recipes):
    """Cria o XML de SharedPreferences com as receitas"""
    # Escapa caracteres especiais para XML
    json_str = json.dumps(recipes, ensure_ascii=False)
    escaped_json = html.escape(json_str)
    
    xml_content = f'''<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="recipes">{escaped_json}</string>
</map>
'''
    return xml_content

def push_recipes(account_id, recipes):
    """Envia as receitas para o dispositivo"""
    prefs_file = f"{account_id}_feed_recipes.xml"
    prefs_path = f"/data/data/{PACKAGE_NAME}/shared_prefs/{prefs_file}"
    
    # Cria o conteúdo XML
    xml_content = create_prefs_xml(recipes)
    
    # Cria arquivo temporário
    with tempfile.NamedTemporaryFile(mode='w', suffix='.xml', delete=False, encoding='utf-8') as f:
        f.write(xml_content)
        temp_file = f.name
    
    try:
        # Push para /sdcard primeiro (acessível pelo adb push)
        temp_device_path = f"/sdcard/temp_recipes_{account_id}.xml"
        push_cmd = f'adb push "{temp_file}" "{temp_device_path}"'
        output, success = run_adb_command(push_cmd)
        
        if not success:
            print(f"❌ Erro ao enviar arquivo: {output}")
            return False
        
        # Move para o local correto usando run-as
        # Primeiro copia para o diretório do app
        copy_cmd = f'adb shell "run-as {PACKAGE_NAME} cp {temp_device_path} {prefs_path}"'
        output, success = run_adb_command(copy_cmd, check=False)
        
        if not success:
            # Tenta método alternativo: cat com redirecionamento
            cat_cmd = f'adb shell "cat {temp_device_path} | run-as {PACKAGE_NAME} tee {prefs_path} > /dev/null"'
            output, success = run_adb_command(cat_cmd, check=False)
            
            if not success:
                # Método 3: escreve diretamente via echo (para conteúdos pequenos)
                # Escapa para shell
                escaped_for_shell = xml_content.replace("'", "'\\''")
                echo_cmd = f"adb shell \"run-as {PACKAGE_NAME} sh -c 'echo \\'{escaped_for_shell}\\' > {prefs_path}'\""
                output, success = run_adb_command(echo_cmd, check=False)
        
        # Limpa arquivo temporário no dispositivo
        run_adb_command(f'adb shell "rm -f {temp_device_path}"', check=False)
        
        # Ajusta permissões
        chmod_cmd = f'adb shell "run-as {PACKAGE_NAME} chmod 660 {prefs_path}"'
        run_adb_command(chmod_cmd, check=False)
        
        return True
        
    finally:
        # Remove arquivo temporário local
        os.unlink(temp_file)

def load_recipes_from_file(file_path):
    """Carrega receitas de um arquivo JSON"""
    with open(file_path, 'r', encoding='utf-8') as f:
        data = json.load(f)
    
    # Suporta tanto o formato com "test_recipes" quanto array direto
    if isinstance(data, dict) and 'test_recipes' in data:
        return data['test_recipes']
    elif isinstance(data, list):
        return data
    else:
        raise ValueError("Formato de arquivo não reconhecido")

def validate_recipe(recipe):
    """Valida estrutura básica de uma receita"""
    required = ['id', 'meta', 'pantry', 'diet', 'kitchen']
    for field in required:
        if field not in recipe:
            return False, f"Campo obrigatório ausente: {field}"
    
    if 'name' not in recipe.get('meta', {}):
        return False, "Campo meta.name ausente"
    
    return True, None

def main():
    if not check_device():
        print("❌ Nenhum dispositivo/emulador conectado!")
        print("   Certifique-se de que o emulador está rodando e o adb está funcionando.")
        sys.exit(1)
    
    if len(sys.argv) < 2:
        print("📋 Uso: python3 push_recipes.py <account_id> <recipe_file.json>")
        print()
        print("📦 Contas disponíveis:")
        accounts = list_accounts()
        if accounts:
            for acc in accounts:
                print(f"   - {acc}")
        else:
            print("   Nenhuma conta encontrada com receitas existentes.")
        print()
        print("💡 Para encontrar o account_id, use: python3 read_recipes.py")
        sys.exit(1)
    
    account_id = sys.argv[1]
    
    if len(sys.argv) < 3:
        print(f"❌ Arquivo de receitas não especificado!")
        print(f"   Uso: python3 push_recipes.py {account_id} <recipe_file.json>")
        sys.exit(1)
    
    recipe_file = sys.argv[2]
    
    if not os.path.exists(recipe_file):
        print(f"❌ Arquivo não encontrado: {recipe_file}")
        sys.exit(1)
    
    # Opções de linha de comando
    append_mode = '--append' in sys.argv
    replace_mode = '--replace' in sys.argv
    
    print(f"📖 Carregando receitas de: {recipe_file}")
    
    try:
        new_recipes = load_recipes_from_file(recipe_file)
    except Exception as e:
        print(f"❌ Erro ao carregar receitas: {e}")
        sys.exit(1)
    
    print(f"   Encontradas {len(new_recipes)} receitas no arquivo")
    
    # Valida receitas
    print("🔍 Validando receitas...")
    for i, recipe in enumerate(new_recipes):
        valid, error = validate_recipe(recipe)
        if not valid:
            print(f"   ❌ Receita {i+1}: {error}")
            sys.exit(1)
        name = recipe.get('meta', {}).get('name', 'Sem nome')
        print(f"   ✓ {name}")
    
    # Lê receitas existentes
    print(f"\n📥 Lendo receitas existentes de: {account_id}")
    existing_recipes = read_existing_recipes(account_id)
    print(f"   Encontradas {len(existing_recipes)} receitas existentes")
    
    # Determina ação
    if replace_mode:
        final_recipes = new_recipes
        print(f"\n🔄 Modo REPLACE: Substituindo todas as receitas")
    elif append_mode:
        # Append: adiciona novas, mantém existentes
        existing_ids = {r.get('id') for r in existing_recipes}
        new_unique = [r for r in new_recipes if r.get('id') not in existing_ids]
        final_recipes = existing_recipes + new_unique
        print(f"\n➕ Modo APPEND: Adicionando {len(new_unique)} novas receitas")
    else:
        # Padrão: merge (atualiza existentes, adiciona novas)
        existing_by_id = {r.get('id'): r for r in existing_recipes}
        for recipe in new_recipes:
            existing_by_id[recipe.get('id')] = recipe
        final_recipes = list(existing_by_id.values())
        print(f"\n🔀 Modo MERGE: Atualizando/adicionando receitas")
    
    print(f"   Total final: {len(final_recipes)} receitas")
    
    # Envia para o dispositivo
    print(f"\n📤 Enviando receitas para o dispositivo...")
    
    if push_recipes(account_id, final_recipes):
        print("✅ Receitas enviadas com sucesso!")
        print()
        print("📋 Receitas no dispositivo:")
        for i, recipe in enumerate(final_recipes, 1):
            name = recipe.get('meta', {}).get('name', 'Sem nome')
            icon = recipe.get('meta', {}).get('icon', '📝')
            print(f"   {i}. {icon} {name}")
        print()
        print("⚠️  IMPORTANTE: Reinicie o app Moshidon para ver as novas receitas!")
        print("   Você pode fazer isso com: adb shell am force-stop " + PACKAGE_NAME)
    else:
        print("❌ Falha ao enviar receitas!")
        sys.exit(1)

if __name__ == "__main__":
    main()
