#!/usr/bin/env python3
"""
Script para extrair logs de decisão do Feed Chef do emulador Android.
"""

import os
import sys
import subprocess
import time

# Package name para builds de debug
PACKAGE_NAME = "org.joinmastodon.android.moshinda.debug"
# Caminho remoto onde os logs são salvos
REMOTE_LOG_DIR = f"/data/data/{PACKAGE_NAME}/files/feed_chef_logs/"
# Caminho local para salvar os logs
LOCAL_LOG_DIR = "feed_chef_logs"

def run_command(command):
    """Executa comando shell e retorna output."""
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

def check_adb():
    """Verifica se ADB está disponível e dispositivo conectado."""
    if not run_command("which adb"):
        print("❌ ADB não encontrado no PATH.")
        return False
        
    devices = run_command("adb devices")
    if not devices or "device" not in devices.split('\n')[1]:
        print("❌ Nenhum dispositivo/emulador conectado.")
        print("   Verifique se o emulador está rodando.")
        return False
        
    return True

def fetch_logs():
    """Baixa os logs do dispositivo."""
    if not check_adb():
        return False

    print(f"📱 Conectado ao dispositivo. Procurando logs em {REMOTE_LOG_DIR}...")
    
    # Verificar se o diretório remoto existe e tem arquivos
    ls_cmd = f"adb shell \"run-as {PACKAGE_NAME} ls {REMOTE_LOG_DIR}\""
    files = run_command(ls_cmd)
    
    if not files:
        print("⚠️  Nenhum log encontrado no dispositivo.")
        print("   Certifique-se de que você rodou o Feed Chef pelo menos uma vez.")
        return False

    # Criar diretório local
    if not os.path.exists(LOCAL_LOG_DIR):
        os.makedirs(LOCAL_LOG_DIR)
        print(f"📂 Criado diretório local: {LOCAL_LOG_DIR}")

    # ADB Pull
    # Nota: run-as não funciona diretamente com pull.
    # Precisamos copiar para /sdcard/ primeiro ou usar cat.
    # Vamos tentar copiar para /sdcard/Download/feed_chef_temp/ e depois puxar de lá.
    
    temp_dir = "/sdcard/Download/feed_chef_temp"
    
    print("🔄 Preparando arquivos para transferência...")
    run_command(f"adb shell mkdir -p {temp_dir}")
    
    # Copiar arquivos usando run-as e cp
    # Precisamos iterar pelos arquivos listados
    file_list = [f.strip() for f in files.split('\n') if f.strip().endswith('.json')]
    count = 0
    
    for filename in file_list:
        remote_path = f"{REMOTE_LOG_DIR}{filename}"
        temp_path = f"{temp_dir}/{filename}"
        
        # Copia para área pública (sdcard)
        copy_cmd = f"adb shell \"run-as {PACKAGE_NAME} cat {remote_path} > {temp_path}\""
        run_command(copy_cmd)
        
        # Puxa do sdcard para local
        pull_cmd = f"adb pull {temp_path} {LOCAL_LOG_DIR}/{filename}"
        run_command(pull_cmd)
        
        count += 1
        print(f"   ⬇️  Baixado: {filename}")

    # Limpeza
    run_command(f"adb shell rm -rf {temp_dir}")
    
    print(f"\n✅ Sucesso! {count} arquivos de log baixados para '{LOCAL_LOG_DIR}/'")
    return True

if __name__ == "__main__":
    fetch_logs()

