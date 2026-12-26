# Mihon AI, contexto completo do projeto

Este arquivo é a fonte de verdade para qualquer agente, pessoa ou modelo que for trabalhar neste fork. Leia inteiro antes de editar. Última atualização: 2026-12-26.

## O que é

Fork pessoal do Mihon, leitor de mangá open source, com leitura automática por IA totalmente offline. Dono do fork: Dudu, Eduardo Evangelista Felix, GitHub @DuduSync. Nome do app: **Mihon AI**. Pacote novo: `app.mihon.ai`, instalado ao lado do Mihon oficial, sem tocar nos dados dele.

Objetivo duplo: acessibilidade para pessoas deficientes visuais que hoje têm dificuldade para ler mangá, e leitura ouvindo para qualquer pessoa vegetar sem olhar a tela. App grátis e open source, sem receita.

## A ideia em uma frase

A IA olha uma captura da página que está na tela, o OCR lê o texto com coordenadas, um modelo de visão pequeno decide quem fala em cada balão e devolve JSON estruturado validado, e uma voz local narra cada fala com voz feminina ou masculina conforme o personagem.

## Pipeline completa

1. **Captura travada na página visível.** O leitor entrega a imagem da página atual. O trabalho fica travado naquela página para não dessincronizar do que está na tela. Se a pessoa rolar, cancela ou enfileira a nova página. Barra de status e interface são cortadas antes da pipeline.
2. **Detector de balões, fase seguinte.** Preferido por licença: Kiuyha/Manga-Bubble-YOLO, Apache 2.0 verificado, onnx leve. Alternativa ogkalu/comic-text-and-bubble-detector, Apache 2.0 verificado, classes bubble, text_bubble e text_free, esta última ajuda a descartar onomatopeia solta. Na primeira versão as caixas do OCR fazem esse papel.
3. **OCR com coordenadas.** Extrai cada bloco de texto e sua posição. Preferido: monkt/paddleocr-onnx, Apache 2.0, rec latino com português, usando a caixa do detector e fugindo do modelo de detecção pesado. OCR dedicado no recorte do balão ganha precisão.
4. **Filtro de lixo da scan.** Descarta site da fonte, marca d'água, crédito, link de Discord e número de página. O que repete igual em toda página e na mesma posição é aprendido e descartado. Provado em teste real: OCR cru lê esse lixo, então o filtro é obrigatório.
5. **Ordem de leitura 100% no código.** Tolerância vertical para balões desalinhados na mesma faixa. Mangá japonês: faixas de cima para baixo, dentro da faixa da direita para a esquerda. Webtoon: cima para baixo. Configurável por obra. O modelo não decide ordem.
6. **Modelo de visão julga, não transcreve.** Recebe a página com balões numerados desenhados por cima e a lista de textos do OCR. Devolve JSON plano por balão. Quem manda no texto é o OCR, quem manda no julgamento é o modelo. Isso evita diálogo inventado.
7. **Validador de JSON com retry.** Sintaxe válida não basta. Todo id aparece exatamente uma vez, speaker dentro do conjunto fechado, ignore só para lixo conhecido. Se inválido, refaz a requisição mostrando o erro ao modelo, limite de 3 tentativas. Esgotado, cai para heurística por posição com voz padrão. A leitura nunca trava esperando modelo teimoso.
8. **Máquina de estados de falante.** Balão conectado repete o último falante sem chamar o modelo. Balão quadrado de borda vira narrador. Bate e volta alterna entre os dois últimos personagens. Sem rabicho claro, o fallback assume em vez de chutar.
9. **Limpeza de texto antes da voz.** Palavra quebrada com hífen, reticências, espaços, pontuação final. Onomatopeia fora de balão filtrada por padrão.
10. **Voz local Pokka Mini.** Feminina: preset `en-us-f2` falando pt-BR, escolhida pelo Dudu ouvindo amostras. Masculina: preset `pt` original. Bundle oficial bgub/pokka para pt-BR, GGUF de terceiro tem ressalva de inglês. Pausas humanas entre balões.
11. **Fila assíncrona.** Pré-síntese da próxima fala enquanto a atual toca, processamento da próxima página em paralelo, cancelamento ao virar a página.
12. **Cache por hash perceptual.** Página já processada não é redublada. Janela dos últimos balões no scroll vertical para não repetir o que já tocou.
13. **Debug visual.** Opção nas configurações salvando print anotada, recortes, OCR e JSON de cada página.

## Schema do JSON

Plano e enxuto, declarado como lista YAML no prompt, que é o formato que o modelo Extract foi treinado para seguir. Imagem única, turno único, decodificação greedy com temperatura 0.

```yaml
- ids: lista de números das caixas que formam a mesma fala
- speaker: um de [female, male, narration, ignore]
- kind: um de [fala, pensamento, grito, sussurro, narracao]
- has_clear_tail: booleano, tem rabicho claro apontando para quem fala
- order: posição na ordem de leitura, começando em 1
```

`has_clear_tail` falso é a válvula de escape: o modelo admite que não sabe e a máquina de estados decide.

## Modelos

Seletor de download nas configurações, modelo baixa sob demanda com progresso e tamanho, nada embutido no APK.

- **Equilibrado: LFM2.5-VL-450M-Extract**, da Liquid AI, GGUF oficial em LiquidAI/LFM2.5-VL-450M-Extract-GGUF, quantização Q4_K_M padrão e Q8_0 como opção de qualidade. Feito para extrair dados de imagem e devolver JSON estruturado. Model card cita 98,9% de JSON válido e 98,8 de F1 de schema em benchmark de 2.000 amostras. Licença LFM Open, uso comercial grátis abaixo de 10 milhões de dólares de receita anual, app grátis e open source não bate no teto.
- **Leve: SmolVLM2-256M**, Apache 2.0, para aparelho fraco, erra mais quem está falando.
- Fora: Qwen por pesado, FastVLM por licença Apple, Gemma E2B e Moondream por peso, leoxs22 por AGPL sem decisão consciente de licença.

Regra de formato: nada de PyTorch `.pt` em celular fraco. Detector em tflite INT8, onnx ou ncnn. VLM em GGUF llama.cpp.

## Backend e Benchmark

Seletor de backend nas configurações: Automático, NPU, GPU, CPU. Automático tenta NPU, depois GPU, depois CPU, com fallback limpo se falhar. Padrão global é CPU funcionando em qualquer Android decente, aceleração é otimização opcional, porque nem todo mundo tem flagship.

Botão de **Benchmark** nas configurações: testa o modelo escolhido em NPU, GPU e CPU no próprio aparelho, mostra tempo por página e tokens por segundo, e permite aplicar o vencedor. Quem decide é o número no aparelho da pessoa, não chute nosso.

NPU no APK entra pelo backend Snapdragon oficial do llama.cpp, ggml-hexagon, ou ONNX com provedor QNN. Só Snapdragon, os outros caem no fallback. O projetor visual pode ficar em CPU ou GPU e só o corpo ir para a NPU.

## Benchmark real medido

Galaxy S25 Ultra do Dudu, Termux, llama.cpp, LFM2.5-VL-450M Q4_K_M, 6 threads, em 2026-12-26:

- Texto: CPU leitura de prompt 353 tok/s e geração 156 tok/s. GPU Vulkan Adreno 830 leitura 387 tok/s e geração 47 tok/s. CPU gera 3,3 vezes mais rápido que a GPU nesse modelo pequeno.
- Imagem de página real processo frio: CPU 11,3 s, GPU 12,9 s. Encode visual cerca de 3,8 s na CPU e 3,2 s na GPU.
- Primeiro teste de JSON: sintaxe válida, agrupamento errado, dividiu um balão em duas falas e perdeu caixa. Prova que validador semântico e retry são obrigatórios.
- Recorte individual por balão ganha precisão mas multiplica chamadas, padrão é uma chamada numerada por página, recorte individual é modo preciso opcional ou retry de balão duvidoso.

## Estado atual do código

Branch `feat/leitura-automatica-ia` neste fork. Implementado:

- Nome Mihon AI e pacote `app.mihon.ai`.
- Aba Leitura automática por IA nas configurações: ativar, seletor de download de modelo com progresso, seletor de backend com fallback, botão de Benchmark com medição real de CPU e detecção honesta de GPU e NPU, vozes, sentido de leitura, modo preciso por balão, debug visual, ler narração e onomatopeia.
- Pipeline em `app/src/main/java/mihon/ai/AiReadingEngine.kt`: catálogo e download, filtro de lixo, schema e prompt YAML, validador sintático e semântico, ordem de leitura, máquina de estados, limpeza de texto, cache por hash, fila assíncrona.
- Preferências em `core/common/src/main/kotlin/mihon/core/common/ai/AiReadingPreferences.kt`.

Pendências, ditas com todas as letras:

- Motor nativo de visão com llama.cpp via JNI ainda não entrou. Sem ele não há julgamento real nem botão de narrar no leitor.
- Voz Pokka compilada para Android arm64 via JNI ainda não entrou.
- OCR e detector integrados ainda não entraram, o pipeline recebe as caixas por contrato.
- Benchmark de GPU e NPU só mede de verdade com o backend nativo.

## Divisão de trabalho

- **Gemini, branch `gemini/modulos-pipeline`:** módulos da pipeline, detector, OCR, validador, máquina de estados, cache, fila, testes unitários desses módulos. Não tocar em UI, configurações, navegação nem build.
- **Muse, branch `feat/leitura-automatica-ia`:** UI, configurações, integração, build, instalação e teste no aparelho.
- Ninguém abre pull request para o upstream mihonapp sem o Dudu mandar depois de funcionar. Crédito de contribuidor importa para ele se um dia enviar.
- Commit pequeno, um assunto por commit, mensagem imperativa curta. Mudança que a pessoa nota ganha entrada no CHANGELOG em palavras simples.
- Não falar pelo Dudu para mantenedor nenhum. Texto para fora é dele, nas palavras dele.

## Regras que não se quebram

- Não apagar dado do Dudu, não desinstalar o Mihon oficial dele, não instalar por cima com assinatura diferente.
- Login, conta e verificação são dele.
- Nada de inventar número de benchmark, compatibilidade ou recurso. Separar fato medido de suposição.
- Licença de modelo e de código se confere na fonte antes de embutir.
- Responder ao Dudu em pt-BR informal e direto, sem travessão nem hífen como pontuação.
