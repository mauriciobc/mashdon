#!/usr/bin/env python3
"""
Cliente API do Mastodon para buscar dados reais
"""

import requests
import time
from typing import List, Dict, Any, Optional
from datetime import datetime
import json


class MastodonAPIError(Exception):
    """Exceção para erros da API do Mastodon"""
    pass


class RateLimitError(MastodonAPIError):
    """Exceção para rate limiting (429)"""
    pass


class MastodonAPIClient:
    """Cliente para fazer requests à API do Mastodon"""
    
    def __init__(self, instance_url: str, access_token: Optional[str] = None):
        """
        Inicializa o cliente API
        
        Args:
            instance_url: URL da instância (ex: 'https://mastodon.social')
            access_token: Token de acesso OAuth (opcional para endpoints públicos)
        """
        # Remove trailing slash
        self.instance_url = instance_url.rstrip('/')
        self.access_token = access_token
        self.base_url = f"{self.instance_url}/api/v1"
        self.session = requests.Session()
        
        # Headers padrão
        self.session.headers.update({
            'User-Agent': 'MoshidonFeedChef/1.0',
            'Content-Type': 'application/json'
        })
        
        if access_token:
            self.session.headers.update({
                'Authorization': f'Bearer {access_token}'
            })
    
    def _make_request(self, method: str, endpoint: str, params: Optional[Dict] = None, 
                     max_retries: int = 3) -> Dict[str, Any]:
        """
        Faz um request HTTP à API
        
        Args:
            method: Método HTTP (GET, POST, etc)
            endpoint: Endpoint da API (ex: '/timelines/public')
            params: Parâmetros da query string
            max_retries: Número máximo de tentativas em caso de rate limit
        
        Returns:
            Resposta JSON da API
            
        Raises:
            RateLimitError: Se atingir rate limit após todas as tentativas
            MastodonAPIError: Para outros erros da API
        """
        url = f"{self.base_url}{endpoint}"
        
        for attempt in range(max_retries):
            try:
                response = self.session.request(method, url, params=params, timeout=30)
                
                # Rate limiting
                if response.status_code == 429:
                    retry_after = int(response.headers.get('Retry-After', 60))
                    if attempt < max_retries - 1:
                        time.sleep(retry_after)
                        continue
                    raise RateLimitError(
                        f"Rate limit atingido. Tente novamente em {retry_after} segundos."
                    )
                
                # Outros erros HTTP
                if response.status_code >= 400:
                    error_msg = f"Erro {response.status_code}"
                    try:
                        error_data = response.json()
                        if 'error' in error_data:
                            error_msg = error_data['error']
                    except (ValueError, json.JSONDecodeError):
                        # Se não conseguir fazer parse do JSON, usa o texto da resposta
                        error_msg = response.text[:200] if response.text else error_msg
                    except (KeyboardInterrupt, SystemExit):
                        # Permite que exceções de sistema sejam propagadas
                        raise
                    raise MastodonAPIError(f"{error_msg} (endpoint: {endpoint})")
                
                # Sucesso
                return response.json()
                
            except requests.exceptions.RequestException as e:
                if attempt < max_retries - 1:
                    time.sleep(2 ** attempt)  # Exponential backoff
                    continue
                raise MastodonAPIError(f"Erro de conexão: {e}")
        
        raise MastodonAPIError("Falha após múltiplas tentativas")
    
    def get_public_timeline(self, local: bool = False, remote: bool = True, 
                           limit: int = 40, max_id: Optional[str] = None,
                           min_id: Optional[str] = None, since_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """
        Busca timeline pública
        
        Args:
            local: Se True, apenas posts locais
            remote: Se True, inclui posts remotos
            limit: Número máximo de posts (padrão: 40)
            max_id: ID máximo para paginação
            min_id: ID mínimo para paginação
            since_id: ID desde quando buscar
        
        Returns:
            Lista de posts (Status objects)
        """
        params = {
            'limit': min(limit, 40)  # API limita a 40
        }
        
        if local:
            params['local'] = 'true'
        if remote:
            params['remote'] = 'true'
        if max_id:
            params['max_id'] = max_id
        if min_id:
            params['min_id'] = min_id
        if since_id:
            params['since_id'] = since_id
        
        return self._make_request('GET', '/timelines/public', params=params)
    
    def get_home_timeline(self, limit: int = 40, max_id: Optional[str] = None,
                         min_id: Optional[str] = None, since_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """
        Busca timeline home (requer autenticação)
        
        Args:
            limit: Número máximo de posts
            max_id: ID máximo para paginação
            min_id: ID mínimo para paginação
            since_id: ID desde quando buscar
        
        Returns:
            Lista de posts
        """
        if not self.access_token:
            raise MastodonAPIError("Timeline home requer autenticação")
        
        params = {
            'limit': min(limit, 40)
        }
        
        if max_id:
            params['max_id'] = max_id
        if min_id:
            params['min_id'] = min_id
        if since_id:
            params['since_id'] = since_id
        
        return self._make_request('GET', '/timelines/home', params=params)
    
    def get_hashtag_timeline(self, tag: str, limit: int = 40, 
                            max_id: Optional[str] = None, min_id: Optional[str] = None,
                            since_id: Optional[str] = None, local: bool = False) -> List[Dict[str, Any]]:
        """
        Busca timeline de hashtag
        
        Args:
            tag: Nome da hashtag (sem #)
            limit: Número máximo de posts
            max_id: ID máximo para paginação
            min_id: ID mínimo para paginação
            since_id: ID desde quando buscar
            local: Se True, apenas posts locais
        
        Returns:
            Lista de posts
        """
        # Remove # se presente
        tag = tag.lstrip('#')
        
        params = {
            'limit': min(limit, 40)
        }
        
        if max_id:
            params['max_id'] = max_id
        if min_id:
            params['min_id'] = min_id
        if since_id:
            params['since_id'] = since_id
        if local:
            params['local'] = 'true'
        
        endpoint = f'/timelines/tag/{tag}'
        return self._make_request('GET', endpoint, params=params)
    
    def get_list_timeline(self, list_id: str, limit: int = 40,
                         max_id: Optional[str] = None, min_id: Optional[str] = None,
                         since_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """
        Busca timeline de lista (requer autenticação)
        
        Args:
            list_id: ID da lista
            limit: Número máximo de posts
            max_id: ID máximo para paginação
            min_id: ID mínimo para paginação
            since_id: ID desde quando buscar
        
        Returns:
            Lista de posts
        """
        if not self.access_token:
            raise MastodonAPIError("Timeline de lista requer autenticação")
        
        params = {
            'limit': min(limit, 40)
        }
        
        if max_id:
            params['max_id'] = max_id
        if min_id:
            params['min_id'] = min_id
        if since_id:
            params['since_id'] = since_id
        
        endpoint = f'/timelines/list/{list_id}'
        return self._make_request('GET', endpoint, params=params)
    
    def test_connection(self) -> bool:
        """
        Testa conexão com a API
        
        Returns:
            True se conexão OK
        """
        try:
            # Tenta buscar timeline pública (não requer auth)
            self.get_public_timeline(limit=1)
            return True
        except Exception:
            return False

