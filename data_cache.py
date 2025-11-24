#!/usr/bin/env python3
"""
Sistema de cache local para posts da API do Mastodon
"""

import json
import sqlite3
from pathlib import Path
from typing import List, Dict, Any, Optional
from datetime import datetime, timedelta
import hashlib


class DataCache:
    """Cache local de dados da API"""
    
    def __init__(self, storage_type: str = 'json', ttl_minutes: int = 5, cache_dir: Optional[str] = None):
        """
        Inicializa o cache
        
        Args:
            storage_type: Tipo de armazenamento ('json' ou 'sqlite')
            ttl_minutes: Tempo de vida do cache em minutos
            cache_dir: Diretório para cache (padrão: ./cache)
        """
        self.storage_type = storage_type
        self.ttl_minutes = ttl_minutes
        self.cache_dir = Path(cache_dir or './cache')
        self.cache_dir.mkdir(exist_ok=True)
        
        if storage_type == 'sqlite':
            self.db_path = self.cache_dir / 'cache.db'
            self._init_sqlite()
    
    def _init_sqlite(self):
        """Inicializa banco SQLite"""
        conn = sqlite3.connect(self.db_path)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS cache (
                key TEXT PRIMARY KEY,
                data TEXT NOT NULL,
                expires_at TEXT NOT NULL
            )
        """)
        conn.commit()
        conn.close()
    
    def _generate_key(self, endpoint: str, params: Dict[str, Any]) -> str:
        """Gera chave única para cache"""
        key_data = f"{endpoint}:{json.dumps(params, sort_keys=True)}"
        return hashlib.md5(key_data.encode()).hexdigest()
    
    def get(self, endpoint: str, params: Dict[str, Any]) -> Optional[List[Dict[str, Any]]]:
        """
        Obtém dados do cache
        
        Args:
            endpoint: Endpoint da API
            params: Parâmetros da query
        
        Returns:
            Dados em cache ou None se expirado/não encontrado
        """
        key = self._generate_key(endpoint, params)
        
        if self.storage_type == 'json':
            return self._get_json(key)
        else:
            return self._get_sqlite(key)
    
    def _get_json(self, key: str) -> Optional[List[Dict[str, Any]]]:
        """Obtém do cache JSON"""
        cache_file = self.cache_dir / f"{key}.json"
        
        if not cache_file.exists():
            return None
        
        try:
            with open(cache_file, 'r', encoding='utf-8') as f:
                data = json.load(f)
            
            expires_at = datetime.fromisoformat(data['expires_at'])
            if datetime.now() > expires_at:
                cache_file.unlink()  # Remove arquivo expirado
                return None
            
            return data['value']
        except Exception:
            return None
    
    def _get_sqlite(self, key: str) -> Optional[List[Dict[str, Any]]]:
        """Obtém do cache SQLite"""
        conn = sqlite3.connect(self.db_path)
        cursor = conn.execute(
            "SELECT data, expires_at FROM cache WHERE key = ?",
            (key,)
        )
        row = cursor.fetchone()
        conn.close()
        
        if not row:
            return None
        
        data_json, expires_at_str = row
        expires_at = datetime.fromisoformat(expires_at_str)
        
        if datetime.now() > expires_at:
            self._delete_sqlite(key)
            return None
        
        return json.loads(data_json)
    
    def set(self, endpoint: str, params: Dict[str, Any], value: List[Dict[str, Any]]):
        """
        Armazena dados no cache
        
        Args:
            endpoint: Endpoint da API
            params: Parâmetros da query
            value: Dados para armazenar
        """
        key = self._generate_key(endpoint, params)
        expires_at = datetime.now() + timedelta(minutes=self.ttl_minutes)
        
        if self.storage_type == 'json':
            self._set_json(key, value, expires_at)
        else:
            self._set_sqlite(key, value, expires_at)
    
    def _set_json(self, key: str, value: List[Dict[str, Any]], expires_at: datetime):
        """Armazena no cache JSON"""
        cache_file = self.cache_dir / f"{key}.json"
        
        data = {
            'value': value,
            'expires_at': expires_at.isoformat()
        }
        
        with open(cache_file, 'w', encoding='utf-8') as f:
            json.dump(data, f, ensure_ascii=False)
    
    def _set_sqlite(self, key: str, value: List[Dict[str, Any]], expires_at: datetime):
        """Armazena no cache SQLite"""
        conn = sqlite3.connect(self.db_path)
        conn.execute(
            "INSERT OR REPLACE INTO cache (key, data, expires_at) VALUES (?, ?, ?)",
            (key, json.dumps(value, ensure_ascii=False), expires_at.isoformat())
        )
        conn.commit()
        conn.close()
    
    def _delete_sqlite(self, key: str):
        """Remove entrada do cache SQLite"""
        conn = sqlite3.connect(self.db_path)
        conn.execute("DELETE FROM cache WHERE key = ?", (key,))
        conn.commit()
        conn.close()
    
    def clear(self):
        """Limpa todo o cache"""
        if self.storage_type == 'json':
            for cache_file in self.cache_dir.glob('*.json'):
                cache_file.unlink()
        else:
            conn = sqlite3.connect(self.db_path)
            conn.execute("DELETE FROM cache")
            conn.commit()
            conn.close()
    
    def cleanup_expired(self):
        """Remove entradas expiradas"""
        if self.storage_type == 'json':
            now = datetime.now()
            for cache_file in self.cache_dir.glob('*.json'):
                try:
                    with open(cache_file, 'r', encoding='utf-8') as f:
                        data = json.load(f)
                    expires_at = datetime.fromisoformat(data['expires_at'])
                    if now > expires_at:
                        cache_file.unlink()
                except Exception:
                    pass
        else:
            conn = sqlite3.connect(self.db_path)
            conn.execute(
                "DELETE FROM cache WHERE expires_at < ?",
                (datetime.now().isoformat(),)
            )
            conn.commit()
            conn.close()

