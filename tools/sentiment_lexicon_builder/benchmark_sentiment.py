#!/usr/bin/env python3
"""
Benchmark do Analisador de Sentimento
Compara desempenho antes e depois do escalonamento do léxico
"""

import json
import time
import statistics
from pathlib import Path
from typing import Dict, List, Tuple
from collections import defaultdict

# Corpus de teste com labels conhecidos
TEST_CORPUS = {
    "pt": [
        # Positivas
        ("Este app é excelente!", 1.0),
        ("Amo este projeto", 1.0),
        ("Maravilhoso trabalho", 1.0),
        ("Estou muito feliz com isso", 1.0),
        ("Perfeito! Adorei", 1.0),
        ("Incrível! Sensacional!", 1.0),
        ("Top demais", 1.0),
        ("Show de bola", 1.0),
        ("Fico grato pela ajuda", 1.0),
        ("Sucesso total", 1.0),
        # Negativas
        ("Horrível! Odeio isso", -1.0),
        ("Péssimo trabalho", -1.0),
        ("Estou triste e frustrado", -1.0),
        ("Terrível experiência", -1.0),
        ("Ruim demais", -1.0),
        ("Lixo completo", -1.0),
        ("Decepcionado com o resultado", -1.0),
        ("Raiva e ódio", -1.0),
        ("Sofrimento e dor", -1.0),
        ("Violência e crueldade", -1.0),
        # Neutras/Mistas
        ("O app é bom mas tem bugs", 0.0),
        ("Funciona mas é lento", 0.0),
        ("Regular, nada especial", 0.0),
        ("Normal, sem surpresas", 0.0),
        ("Mais ou menos", 0.0),
        # Com emojis
        ("Amo isso ❤️", 1.0),
        ("Perfeito! 😍", 1.0),
        ("Terrível 😢", -1.0),
        ("Ruim 💔", -1.0),
        ("Ótimo! 🔥", 1.0),
    ],
    "en": [
        # Positivas
        ("This app is excellent!", 1.0),
        ("I love this project", 1.0),
        ("Wonderful work", 1.0),
        ("I'm very happy with this", 1.0),
        ("Perfect! I adore it", 1.0),
        ("Amazing! Fantastic!", 1.0),
        ("Great stuff", 1.0),
        ("Outstanding quality", 1.0),
        ("I'm grateful for the help", 1.0),
        ("Total success", 1.0),
        # Negativas
        ("Horrible! I hate this", -1.0),
        ("Awful work", -1.0),
        ("I'm sad and frustrated", -1.0),
        ("Terrible experience", -1.0),
        ("Really bad", -1.0),
        ("Complete trash", -1.0),
        ("Disappointed with the result", -1.0),
        ("Anger and hate", -1.0),
        ("Suffering and pain", -1.0),
        ("Violence and cruelty", -1.0),
        # Neutras/Mistas
        ("The app is good but has bugs", 0.0),
        ("Works but is slow", 0.0),
        ("Average, nothing special", 0.0),
        ("Normal, no surprises", 0.0),
        ("So-so", 0.0),
        # Com emojis
        ("Love this ❤️", 1.0),
        ("Perfect! 😍", 1.0),
        ("Terrible 😢", -1.0),
        ("Bad 💔", -1.0),
        ("Great! 🔥", 1.0),
    ]
}


class SentimentBenchmark:
    """Simula o comportamento do SimpleSentimentAnalyzer em Python"""
    
    def __init__(self, json_path: Path):
        with open(json_path, 'r', encoding='utf-8') as f:
            self.data = json.load(f)
        self.languages = [k for k in self.data.keys() if not k.startswith('_')]
    
    def analyze_sentiment(self, text: str, language: str) -> float:
        """Simulação simplificada do analyzeSentiment"""
        lang = language.lower()[:2]
        if lang not in self.data:
            lang = "en"
        
        lang_data = self.data.get(lang, {})
        lexicon = lang_data.get("lexicon", {})
        emojis = lang_data.get("emojis", {})
        
        # Tokenizar (simplificado)
        words = text.lower().split()
        emoji_list = self._extract_emojis(text)
        
        sum_score = 0.0
        
        # Somar emojis
        for emoji in emoji_list:
            score = emojis.get(emoji)
            if score is None:
                # Fallback: tentar com/sem FE0F
                if emoji.endswith('\ufe0f'):
                    score = emojis.get(emoji[:-1])
                else:
                    score = emojis.get(emoji + '\ufe0f')
            if score is not None:
                sum_score += score
        
        # Somar palavras
        for word in words:
            # Limpar pontuação básica
            word = word.strip('.,!?;:')
            score = lexicon.get(word)
            if score is not None:
                sum_score += score
        
        # Normalização VADER simplificada
        if sum_score == 0:
            return 0.0
        
        alpha = 15.0
        compound = sum_score / ((sum_score * sum_score + alpha) ** 0.5)
        return max(-1.0, min(1.0, compound))
    
    def _extract_emojis(self, text: str) -> List[str]:
        """Extrai emojis do texto (simulação do TextProcessor)"""
        import re
        # Pattern simplificado que inclui FE0F
        pattern = re.compile(
            r'[\U0001F300-\U0001F9FF]'
            r'|[\u2600-\u26FF]'
            r'|[\u2700-\u27BF]'
            r'|[\u2764\uFE0F]'  # Heart com variation selector
        )
        emojis = []
        for match in pattern.finditer(text):
            emojis.append(match.group())
        return emojis
    
    def get_lexicon_size(self, language: str) -> int:
        """Retorna tamanho do léxico para um idioma"""
        lang_data = self.data.get(language, {})
        lexicon = lang_data.get("lexicon", {})
        return len(lexicon)
    
    def get_emoji_count(self, language: str) -> int:
        """Retorna quantidade de emojis para um idioma"""
        lang_data = self.data.get(language, {})
        emojis = lang_data.get("emojis", {})
        return len(emojis)


def calculate_coverage(benchmark: SentimentBenchmark, corpus: List[Tuple[str, float]], language: str) -> float:
    """Calcula % de palavras do corpus que estão no léxico"""
    lang_data = benchmark.data.get(language, {})
    lexicon = lang_data.get("lexicon", {})
    
    total_words = 0
    found_words = 0
    
    for text, _ in corpus:
        words = text.lower().split()
        for word in words:
            word = word.strip('.,!?;:')
            if len(word) > 2:  # Ignorar palavras muito curtas
                total_words += 1
                if word in lexicon:
                    found_words += 1
    
    return (found_words / total_words * 100) if total_words > 0 else 0.0


def calculate_accuracy(benchmark: SentimentBenchmark, corpus: List[Tuple[str, float]], language: str) -> Dict[str, float]:
    """Calcula precisão: correlação entre scores previstos e labels esperados"""
    predictions = []
    expected = []
    
    for text, expected_label in corpus:
        score = benchmark.analyze_sentiment(text, language)
        predictions.append(score)
        expected.append(expected_label)
    
    # Correlação de Pearson simplificada
    if len(predictions) < 2:
        return {"correlation": 0.0, "mae": 0.0}
    
    mean_pred = statistics.mean(predictions)
    mean_exp = statistics.mean(expected)
    
    numerator = sum((p - mean_pred) * (e - mean_exp) for p, e in zip(predictions, expected))
    denom_pred = sum((p - mean_pred) ** 2 for p in predictions) ** 0.5
    denom_exp = sum((e - mean_exp) ** 2 for e in expected) ** 0.5
    
    correlation = (numerator / (denom_pred * denom_exp)) if (denom_pred * denom_exp) > 0 else 0.0
    
    # Mean Absolute Error
    mae = statistics.mean(abs(p - e) for p, e in zip(predictions, expected))
    
    return {"correlation": correlation, "mae": mae}


def measure_performance(benchmark: SentimentBenchmark, corpus: List[Tuple[str, float]], language: str) -> Dict[str, float]:
    """Mede tempo de execução"""
    times = []
    for text, _ in corpus:
        start = time.perf_counter()
        benchmark.analyze_sentiment(text, language)
        times.append(time.perf_counter() - start)
    
    return {
        "avg_time_ms": statistics.mean(times) * 1000,
        "p95_time_ms": statistics.quantiles(times, n=20)[18] * 1000 if len(times) > 1 else times[0] * 1000,
        "total_time_ms": sum(times) * 1000
    }


def run_benchmark(json_path: Path, output_path: Path = None) -> Dict:
    """Executa benchmark completo"""
    print(f"\n{'='*60}")
    print(f"Benchmark: {json_path.name}")
    print(f"{'='*60}\n")
    
    benchmark = SentimentBenchmark(json_path)
    results = {}
    
    for lang in ["pt", "en"]:
        if lang not in TEST_CORPUS:
            continue
        
        print(f"\n[{lang.upper()}]")
        corpus = TEST_CORPUS[lang]
        
        # Métricas
        lexicon_size = benchmark.get_lexicon_size(lang)
        emoji_count = benchmark.get_emoji_count(lang)
        coverage = calculate_coverage(benchmark, corpus, lang)
        accuracy = calculate_accuracy(benchmark, corpus, lang)
        performance = measure_performance(benchmark, corpus, lang)
        
        results[lang] = {
            "lexicon_size": lexicon_size,
            "emoji_count": emoji_count,
            "coverage_pct": coverage,
            "correlation": accuracy["correlation"],
            "mae": accuracy["mae"],
            "avg_time_ms": performance["avg_time_ms"],
            "p95_time_ms": performance["p95_time_ms"],
            "total_time_ms": performance["total_time_ms"]
        }
        
        print(f"  Lexicon size: {lexicon_size} words")
        print(f"  Emoji count: {emoji_count}")
        print(f"  Coverage: {coverage:.1f}%")
        print(f"  Correlation: {accuracy['correlation']:.3f}")
        print(f"  MAE: {accuracy['mae']:.3f}")
        print(f"  Avg time: {performance['avg_time_ms']:.2f}ms")
        print(f"  P95 time: {performance['p95_time_ms']:.2f}ms")
    
    if output_path:
        with open(output_path, 'w', encoding='utf-8') as f:
            json.dump(results, f, indent=2, ensure_ascii=False)
        print(f"\nResults saved to: {output_path}")
    
    return results


def compare_results(before: Dict, after: Dict, output_path: Path):
    """Compara resultados antes/depois e gera relatório"""
    print(f"\n{'='*60}")
    print("COMPARATIVE REPORT")
    print(f"{'='*60}\n")
    
    report = []
    report.append("# Benchmark Comparativo: Antes vs Depois do Escalonamento\n")
    report.append(f"Gerado em: {time.strftime('%Y-%m-%d %H:%M:%S')}\n\n")
    
    for lang in ["pt", "en"]:
        if lang not in before or lang not in after:
            continue
        
        b = before[lang]
        a = after[lang]
        
        report.append(f"## {lang.upper()}\n\n")
        report.append("| Métrica | Antes | Depois | Mudança |\n")
        report.append("|---------|-------|--------|----------|\n")
        
        # Lexicon size
        size_diff = a["lexicon_size"] - b["lexicon_size"]
        size_pct = (size_diff / b["lexicon_size"] * 100) if b["lexicon_size"] > 0 else 0
        report.append(f"| Lexicon Size | {b['lexicon_size']} | {a['lexicon_size']} | {size_diff:+d} ({size_pct:+.1f}%) |\n")
        
        # Coverage
        cov_diff = a["coverage_pct"] - b["coverage_pct"]
        report.append(f"| Coverage | {b['coverage_pct']:.1f}% | {a['coverage_pct']:.1f}% | {cov_diff:+.1f}pp |\n")
        
        # Correlation
        corr_diff = a["correlation"] - b["correlation"]
        report.append(f"| Correlation | {b['correlation']:.3f} | {a['correlation']:.3f} | {corr_diff:+.3f} |\n")
        
        # MAE
        mae_diff = a["mae"] - b["mae"]
        report.append(f"| MAE | {b['mae']:.3f} | {a['mae']:.3f} | {mae_diff:+.3f} |\n")
        
        # Performance
        perf_diff = a["avg_time_ms"] - b["avg_time_ms"]
        perf_pct = (perf_diff / b["avg_time_ms"] * 100) if b["avg_time_ms"] > 0 else 0
        report.append(f"| Avg Time | {b['avg_time_ms']:.2f}ms | {a['avg_time_ms']:.2f}ms | {perf_diff:+.2f}ms ({perf_pct:+.1f}%) |\n")
        
        report.append("\n")
    
    report_text = "".join(report)
    
    with open(output_path, 'w', encoding='utf-8') as f:
        f.write(report_text)
    
    print(report_text)
    print(f"\nFull report saved to: {output_path}")


def main():
    import argparse
    parser = argparse.ArgumentParser(description="Benchmark do analisador de sentimento")
    parser.add_argument('--json', required=True, help="Caminho para sentiment_words.json")
    parser.add_argument('--output', help="Salvar resultados JSON")
    parser.add_argument('--compare-before', help="JSON com resultados anteriores para comparação")
    parser.add_argument('--compare-report', help="Gerar relatório markdown comparativo")
    
    args = parser.parse_args()
    
    json_path = Path(args.json)
    if not json_path.exists():
        print(f"Error: {json_path} not found")
        return 1
    
    results = run_benchmark(json_path, args.output)
    
    if args.compare_before and args.compare_report:
        before_path = Path(args.compare_before)
        if before_path.exists():
            with open(before_path, 'r') as f:
                before = json.load(f)
            compare_results(before, results, Path(args.compare_report))
        else:
            print(f"Warning: {before_path} not found, skipping comparison")
    
    return 0


if __name__ == '__main__':
    exit(main())

