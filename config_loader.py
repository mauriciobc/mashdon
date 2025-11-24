#!/usr/bin/env python3
"""
Carrega configuração de arquivo JSON ou variáveis de ambiente
"""

import json
import os
from pathlib import Path
from typing import Dict, Any, Optional


class ConfigLoader:
    """Carrega e gerencia configuração"""
    
    def __init__(self, config_file: Optional[str] = None):
        """
        Inicializa o loader de configuração
        
        Args:
            config_file: Caminho para arquivo de configuração (opcional)
        """
        self.config_file = config_file or self._find_config_file()
        self.config = self._load_config()
    
    def _find_config_file(self) -> Optional[str]:
        """Procura arquivo config.json no diretório atual"""
        current_dir = Path.cwd()
        config_path = current_dir / 'config.json'
        if config_path.exists():
            return str(config_path)
        return None
    
    def _load_config(self) -> Dict[str, Any]:
        """Carrega configuração de arquivo ou variáveis de ambiente"""
        config = {}
        
        # Carrega de arquivo se existir
        if self.config_file and Path(self.config_file).exists():
            try:
                with open(self.config_file, 'r', encoding='utf-8') as f:
                    config = json.load(f)
            except Exception as e:
                print(f"⚠️  Erro ao carregar config.json: {e}")
        
        # Variáveis de ambiente têm prioridade
        instance_url = os.getenv('MASTODON_INSTANCE_URL') or config.get('mastodon', {}).get('instance_url')
        access_token = os.getenv('MASTODON_ACCESS_TOKEN') or config.get('mastodon', {}).get('access_token')
        
        # Atualiza config com valores de env
        if 'mastodon' not in config:
            config['mastodon'] = {}
        
        if instance_url:
            config['mastodon']['instance_url'] = instance_url
        if access_token:
            config['mastodon']['access_token'] = access_token
        
        # Valores padrão
        if 'cache' not in config:
            config['cache'] = {
                'enabled': True,
                'ttl_minutes': 5,
                'storage': 'json'
            }
        
        if 'api' not in config:
            config['api'] = {
                'timeout': 30,
                'max_retries': 3
            }
        
        return config
    
    def get(self, key: str, default: Any = None) -> Any:
        """Obtém valor de configuração usando notação de ponto (ex: 'mastodon.instance_url')"""
        keys = key.split('.')
        value = self.config
        
        for k in keys:
            if isinstance(value, dict):
                value = value.get(k)
                if value is None:
                    return default
            else:
                return default
        
        return value if value is not None else default
    
    def get_mastodon_config(self) -> Dict[str, Any]:
        """Obtém configuração do Mastodon"""
        return {
            'instance_url': self.get('mastodon.instance_url'),
            'access_token': self.get('mastodon.access_token')
        }
    
    def get_cache_config(self) -> Dict[str, Any]:
        """Obtém configuração de cache"""
        return {
            'enabled': self.get('cache.enabled', True),
            'ttl_minutes': self.get('cache.ttl_minutes', 5),
            'storage': self.get('cache.storage', 'json')
        }

