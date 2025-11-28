#!/usr/bin/env python3
"""
Script para extrair logs de decisão do Feed Chef do emulador Android.
"""

import os
import sys
import subprocess
import time
import shlex
import logging
from typing import Union, List, NamedTuple

# Package name para builds de debug
PACKAGE_NAME = "org.joinmastodon.android.moshinda.debug"
# Caminho remoto onde os logs são salvos
REMOTE_LOG_DIR = f"/data/data/{PACKAGE_NAME}/files/feed_chef_logs/"
# Caminho local para salvar os logs
LOCAL_LOG_DIR = "feed_chef_logs"

# Configurar logging
logging.basicConfig(
    level=logging.WARNING,
    format='%(levelname)s: %(message)s'
)
logger = logging.getLogger(__name__)


class CommandResult(NamedTuple):
    """Resultado estruturado de execução de comando."""
    stdout: Union[str, bytes]  # Pode ser str ou bytes dependendo do comando
    stderr: str
    returncode: int
    success: bool
    
    def get_output(self) -> str:
        """Retorna stdout sem espaços em branco no início/fim."""
        if isinstance(self.stdout, bytes):
            return self.stdout.decode('utf-8', errors='replace').strip()
        return self.stdout.strip() if self.stdout else ""
    
    def get_error(self) -> str:
        """Retorna stderr sem espaços em branco no início/fim."""
        return self.stderr.strip() if self.stderr else ""


def run_command_binary(
    command: Union[str, List[str]],
    use_shell: bool = False,
    log_errors: bool = True
) -> CommandResult:
    """
    Executa comando e retorna stdout como bytes (não decodificado).
    Útil para adb exec-out que retorna dados binários.
    """
    if isinstance(command, str):
        if use_shell:
            cmd_list = command
        else:
            try:
                cmd_list = shlex.split(command)
            except ValueError as e:
                logger.warning(f"Falha ao fazer parse do comando '{command}': {e}. "
                             f"Usando shell=True como fallback.")
                use_shell = True
                cmd_list = command
    else:
        cmd_list = command
        use_shell = False
    
    try:
        result = subprocess.run(
            cmd_list,
            shell=use_shell,
            capture_output=True,
            text=False,  # Capturar bytes
            check=False
        )
        
        success = result.returncode == 0
        
        if not success and log_errors:
            stderr_text = result.stderr.decode('utf-8', errors='replace') if result.stderr else ""
            logger.error(
                f"Comando falhou (código {result.returncode}): {command}\n"
                f"stderr: {stderr_text}"
            )
        
        return CommandResult(
            stdout=result.stdout or b"",
            stderr=result.stderr.decode('utf-8', errors='replace') if result.stderr else "",
            returncode=result.returncode,
            success=success
        )
    
    except Exception as e:
        error_msg = str(e)
        logger.error(f"Erro ao executar comando '{command}': {error_msg}")
        return CommandResult(
            stdout=b"",
            stderr=error_msg,
            returncode=-1,
            success=False
        )


def run_command(
    command: Union[str, List[str]],
    use_shell: bool = False,
    log_errors: bool = True
) -> CommandResult:
    """
    Executa comando de forma segura e retorna resultado estruturado.
    
    Args:
        command: Comando como string ou lista de argumentos.
                 Se string e use_shell=False, será parseada com shlex.split().
        use_shell: Se True, usa shell=True (apenas quando necessário para features do shell).
                   Por padrão False para segurança.
        log_errors: Se True, loga erros quando returncode != 0.
    
    Returns:
        CommandResult com stdout, stderr, returncode e success.
    """
    # Converter string para lista se necessário
    if isinstance(command, str):
        if use_shell:
            # Para comandos com shell features, usar shell=True mas sanitizar
            # inputs críticos quando possível
            cmd_list = command
        else:
            # Parse seguro da string em lista de argumentos
            try:
                cmd_list = shlex.split(command)
            except ValueError as e:
                # Se parsing falhar, logar e tentar com shell (menos seguro)
                logger.warning(f"Falha ao fazer parse do comando '{command}': {e}. "
                             f"Usando shell=True como fallback.")
                use_shell = True
                cmd_list = command
    else:
        cmd_list = command
        use_shell = False  # Lista nunca precisa shell
    
    # Executar comando
    try:
        result = subprocess.run(
            cmd_list,
            shell=use_shell,
            capture_output=True,
            text=True,
            check=False  # Não levantar exceção, retornar código
        )
        
        success = result.returncode == 0
        
        # Logar erros se solicitado
        if not success and log_errors:
            logger.error(
                f"Comando falhou (código {result.returncode}): {command}\n"
                f"stderr: {result.stderr}"
            )
        
        return CommandResult(
            stdout=result.stdout or "",
            stderr=result.stderr or "",
            returncode=result.returncode,
            success=success
        )
    
    except Exception as e:
        # Capturar outras exceções (ex: FileNotFoundError)
        error_msg = str(e)
        logger.error(f"Erro ao executar comando '{command}': {error_msg}")
        return CommandResult(
            stdout="",
            stderr=error_msg,
            returncode=-1,
            success=False
        )

def check_adb():
    """Verifica se ADB está disponível e dispositivo conectado."""
    result = run_command(["which", "adb"])
    if not result.success or not result.get_output():
        print("❌ ADB não encontrado no PATH.")
        return False
        
    result = run_command(["adb", "devices"])
    if not result.success:
        print(f"❌ Erro ao verificar dispositivos: {result.get_error()}")
        return False
    
    devices_output = result.get_output()
    if not devices_output:
        print("❌ Nenhum dispositivo/emulador conectado.")
        print("   Verifique se o emulador está rodando.")
        return False
    
    lines = devices_output.split('\n')
    if len(lines) < 2 or "device" not in lines[1]:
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
    # Comando com aspas aninhadas precisa de shell, mas sanitizamos inputs
    ls_cmd = f'adb shell "run-as {shlex.quote(PACKAGE_NAME)} ls {shlex.quote(REMOTE_LOG_DIR)}"'
    result = run_command(ls_cmd, use_shell=True)
    
    if not result.success:
        print(f"⚠️  Erro ao listar logs: {result.get_error()}")
        print("   Certifique-se de que você rodou o Feed Chef pelo menos uma vez.")
        return False
    
    files = result.get_output()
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
    result = run_command(["adb", "shell", "mkdir", "-p", temp_dir])
    if not result.success:
        print(f"⚠️  Aviso: Falha ao criar diretório temporário: {result.get_error()}")
        # Continuar mesmo assim, pode já existir
    
    # Copiar arquivos usando run-as e cat
    # Precisamos iterar pelos arquivos listados
    file_list = [f.strip() for f in files.split('\n') if f.strip().endswith('.json')]
    count = 0
    
    for filename in file_list:
        # Construir paths (filename vem de arquivos do sistema, mas usamos lista de args para segurança)
        remote_path = f"{REMOTE_LOG_DIR}{filename}"
        local_path = f"{LOCAL_LOG_DIR}/{filename}"
        
        # Método 1: Tentar usar adb exec-out para capturar stdout diretamente
        # Isso evita problemas de permissão e redirecionamento
        cat_cmd = f'adb exec-out run-as {shlex.quote(PACKAGE_NAME)} cat {shlex.quote(remote_path)}'
        result = run_command_binary(cat_cmd, use_shell=True)
        
        if result.success and result.stdout:
            # Escrever conteúdo diretamente no arquivo local
            try:
                with open(local_path, 'wb') as f:
                    # exec-out retorna bytes diretamente
                    f.write(result.stdout)
                
                # Verificar se o arquivo foi criado com sucesso
                if os.path.exists(local_path) and os.path.getsize(local_path) > 0:
                    count += 1
                    print(f"   ⬇️  Baixado: {filename} ({os.path.getsize(local_path)} bytes)")
                else:
                    print(f"   ⚠️  Arquivo {filename} foi criado mas está vazio")
                    if os.path.exists(local_path):
                        os.remove(local_path)
            except Exception as e:
                print(f"   ⚠️  Erro ao escrever {filename}: {e}")
                continue
        else:
            # Método 2: Fallback usando cópia via sdcard (método original melhorado)
            temp_path = f"{temp_dir}/{filename}"
            
            # Usar sh -c para garantir que o redirecionamento seja executado no contexto correto
            copy_cmd = (
                f'adb shell sh -c "run-as {shlex.quote(PACKAGE_NAME)} '
                f'cat {shlex.quote(remote_path)} > {shlex.quote(temp_path)}"'
            )
            result = run_command(copy_cmd, use_shell=True)
            if not result.success:
                print(f"   ⚠️  Falha ao copiar {filename}: {result.get_error()}")
                continue
            
            # Verificar se o arquivo temporário foi criado e tem conteúdo
            size_check_cmd = f'adb shell "test -s {shlex.quote(temp_path)} && echo OK || echo EMPTY"'
            size_result = run_command(size_check_cmd, use_shell=True)
            if not size_result.success or size_result.get_output().strip() != "OK":
                print(f"   ⚠️  Arquivo {filename} está vazio ou não foi criado corretamente")
                # Limpar arquivo vazio se existir
                run_command(["adb", "shell", "rm", "-f", temp_path])
                continue
            
            # Puxa do sdcard para local
            result = run_command(["adb", "pull", temp_path, local_path])
            if not result.success:
                print(f"   ⚠️  Falha ao baixar {filename}: {result.get_error()}")
                continue
            
            # Verificar se o arquivo local foi criado e tem conteúdo
            if os.path.exists(local_path) and os.path.getsize(local_path) > 0:
                count += 1
                print(f"   ⬇️  Baixado: {filename} ({os.path.getsize(local_path)} bytes)")
            else:
                print(f"   ⚠️  Arquivo {filename} baixado mas está vazio")
                if os.path.exists(local_path):
                    os.remove(local_path)

    # Limpeza
    result = run_command(["adb", "shell", "rm", "-rf", temp_dir])
    if not result.success:
        print(f"⚠️  Aviso: Falha ao limpar diretório temporário: {result.get_error()}")
    
    print(f"\n✅ Sucesso! {count} arquivos de log baixados para '{LOCAL_LOG_DIR}/'")
    return True

if __name__ == "__main__":
    fetch_logs()

