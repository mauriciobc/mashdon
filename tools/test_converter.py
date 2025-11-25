#!/usr/bin/env python3
"""
Script de teste para validar conversão do OpenThesaurus
"""

import json
import sys
import os

def test_json_format(file_path):
    """Testa formato JSON gerado"""
    print(f"Testando arquivo: {file_path}")
    print("=" * 60)
    
    errors = []
    warnings = []
    
    # 1. Verificar se arquivo existe
    if not os.path.exists(file_path):
        print(f"✗ Erro: Arquivo não encontrado: {file_path}")
        return False
    
    # 2. Verificar se é JSON válido
    try:
        with open(file_path, 'r', encoding='utf-8') as f:
            data = json.load(f)
    except json.JSONDecodeError as e:
        print(f"✗ Erro: JSON inválido: {e}")
        return False
    except Exception as e:
        print(f"✗ Erro ao ler arquivo: {e}")
        return False
    
    print("✓ JSON válido")
    
    # 3. Verificar estrutura
    if not isinstance(data, dict):
        errors.append("JSON deve ser um objeto (dicionário)")
        return False
    else:
        print(f"✓ Estrutura correta (dicionário com {len(data)} entradas)")
    
    # 3.1 Detectar formato (multilíngue ou monolíngue)
    is_multilingual = False
    if '_metadata' in data:
        metadata = data.get('_metadata', {})
        if isinstance(metadata, dict) and metadata.get('format') == 'multilingual':
            is_multilingual = True
        # Também verificar se tem chaves de idioma
        lang_keys = [k for k in data.keys() if not k.startswith('_') and isinstance(data.get(k), dict)]
        if lang_keys:
            is_multilingual = True
    
    if is_multilingual:
        print("✓ Formato multilíngue detectado")
    else:
        print("✓ Formato monolíngue detectado")
    
    # 4. Verificar formato de cada entrada
    total_synonyms = 0
    total_terms = 0
    terms_with_issues = []
    
    if is_multilingual:
        # Formato multilíngue: {lang: {term: [synonyms]}}
        languages = {}
        for key, value in data.items():
            if key.startswith('_'):
                continue
            
            if isinstance(value, dict):
                # É uma seção de idioma
                languages[key] = value
                for term, synonyms in value.items():
                    total_terms += 1
                    
                    # Verificar se sinônimos é lista
                    if not isinstance(synonyms, list):
                        errors.append(f"Sinônimos de '{term}' em '{key}' não é uma lista")
                        continue
                    
                    # Verificar se todos os sinônimos são strings
                    for syn in synonyms:
                        if not isinstance(syn, str):
                            errors.append(f"Sinônimo '{syn}' de '{term}' em '{key}' não é string")
                    
                    # Verificar lowercase
                    if term != term.lower():
                        warnings.append(f"Termo '{term}' em '{key}' não está em lowercase")
                    
                    # Verificar duplicatas
                    if len(synonyms) != len(set(synonyms)):
                        warnings.append(f"Termo '{term}' em '{key}' tem sinônimos duplicados")
                    
                    # Verificar se termo está na lista de sinônimos
                    if term in synonyms:
                        warnings.append(f"Termo '{term}' em '{key}' está na própria lista de sinônimos")
                    
                    total_synonyms += len(synonyms)
            else:
                errors.append(f"Chave '{key}' não é um dicionário (esperado seção de idioma)")
        
        print(f"  Idiomas encontrados: {', '.join(sorted(languages.keys()))}")
    else:
        # Formato monolíngue legado: {term: [synonyms]}
        for term, synonyms in data.items():
            # Ignorar campos de metadados (começam com _)
            if term.startswith('_'):
                continue
            
            total_terms += 1
            
            # Verificar se termo é string
            if not isinstance(term, str):
                errors.append(f"Termo '{term}' não é string")
                continue
            
            # Verificar se sinônimos é lista
            if not isinstance(synonyms, list):
                errors.append(f"Sinônimos de '{term}' não é uma lista")
                continue
            
            # Verificar se todos os sinônimos são strings
            for syn in synonyms:
                if not isinstance(syn, str):
                    errors.append(f"Sinônimo '{syn}' de '{term}' não é string")
            
            # Verificar lowercase
            if term != term.lower():
                warnings.append(f"Termo '{term}' não está em lowercase")
            
            # Verificar duplicatas
            if len(synonyms) != len(set(synonyms)):
                warnings.append(f"Termo '{term}' tem sinônimos duplicados")
            
            # Verificar se termo está na lista de sinônimos
            if term in synonyms:
                warnings.append(f"Termo '{term}' está na própria lista de sinônimos")
            
            total_synonyms += len(synonyms)
    
    # 5. Verificar encoding UTF-8
    try:
        with open(file_path, 'r', encoding='utf-8') as f:
            content = f.read()
        # Tentar detectar caracteres não-ASCII
        has_unicode = any(ord(c) > 127 for c in content)
        if has_unicode:
            print("✓ Contém caracteres Unicode (UTF-8)")
    except Exception as e:
        warnings.append(f"Erro ao verificar encoding: {e}")
    
    # 6. Estatísticas
    print(f"\nEstatísticas:")
    if is_multilingual:
        print(f"  Total de termos: {total_terms}")
        print(f"  Total de sinônimos: {total_synonyms}")
        print(f"  Média de sinônimos por termo: {total_synonyms / total_terms if total_terms > 0 else 0:.1f}")
    else:
        print(f"  Total de termos: {total_terms}")
        print(f"  Total de sinônimos: {total_synonyms}")
        print(f"  Média de sinônimos por termo: {total_synonyms / total_terms if total_terms > 0 else 0:.1f}")
    
    # 7. Verificar termos de exemplo
    test_terms = ['cat', 'dog', 'happy', 'tech', 'code']
    print(f"\nVerificando termos de exemplo:")
    if is_multilingual:
        for term in test_terms:
            found = False
            for lang, lang_data in data.items():
                if lang.startswith('_'):
                    continue
                if isinstance(lang_data, dict) and term in lang_data:
                    print(f"  ✓ '{term}' em '{lang}': {len(lang_data[term])} sinônimos")
                    found = True
            if not found:
                print(f"  - '{term}': não encontrado")
    else:
        for term in test_terms:
            if term in data:
                print(f"  ✓ '{term}': {len(data[term])} sinônimos")
            else:
                print(f"  - '{term}': não encontrado")
    
    # 8. Relatório de erros e avisos
    if errors:
        print(f"\n✗ Erros encontrados ({len(errors)}):")
        for error in errors[:10]:
            print(f"  - {error}")
        if len(errors) > 10:
            print(f"  ... e mais {len(errors) - 10} erros")
    
    if warnings:
        print(f"\n⚠ Avisos ({len(warnings)}):")
        for warning in warnings[:10]:
            print(f"  - {warning}")
        if len(warnings) > 10:
            print(f"  ... e mais {len(warnings) - 10} avisos")
    
    # 9. Resultado final
    print("\n" + "=" * 60)
    if errors:
        print("✗ TESTE FALHOU - Corrija os erros antes de usar")
        return False
    elif warnings:
        print("⚠ TESTE PASSOU COM AVISOS - Verifique os avisos")
        return True
    else:
        print("✓ TESTE PASSOU - Arquivo válido e pronto para uso")
        return True

if __name__ == '__main__':
    if len(sys.argv) < 2:
        print("Uso: python test_converter.py <caminho_para_synonyms.json>")
        sys.exit(1)
    
    success = test_json_format(sys.argv[1])
    sys.exit(0 if success else 1)

