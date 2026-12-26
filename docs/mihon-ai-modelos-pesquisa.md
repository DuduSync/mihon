# Pesquisa de Licencas e Arquivos Exatos (Detectores e OCR)

Data: 2026-12-26
Branch: `gemini/modulos-pipeline`
Regra: Nenhum arquivo PyTorch (`.pt`) em celular. Detectores em ONNX/TFLite INT8, VLM em GGUF (`temperature = 0`).

## 1. `Kiuyha/Manga-Bubble-YOLO`
- **Fonte:** https://huggingface.co/Kiuyha/Manga-Bubble-YOLO (aba *Files and versions* verificada em 2026-12-26)
- **Licenca:** `apache-2.0` (README.md metadata: `license: apache-2.0`)
- **Arquivos ONNX (usar no mobile):**
  - `onnx/yolo26n.onnx` (**6.07 MB**) — recomendado para celular fraco
  - `onnx/yolo26s.onnx` (**20.3 MB**)
- **Arquivos PyTorch (apenas desktop/referencia, NAO rodar no celular):**
  - `weights/yolo26n.pt` (5.36 MB)
  - `weights/yolo26s.pt` (20.3 MB)
- **Observacao:** dataset de treino mistura `Manga109-s` + MangaDex (dataset nao redistribuido). Arquitetura YOLO26 end-to-end sem NMS.

## 2. `ogkalu/comic-text-and-bubble-detector`
- **Fonte:** https://huggingface.co/ogkalu/comic-text-and-bubble-detector/tree/main
- **Licenca:** `apache-2.0` (commit `8b44d61` no README.md)
- **Arquivos ONNX (usar no mobile):**
  - `detector-v4-s_int8.onnx` (**11.1 MB**) — recomendado (INT8 leve)
  - `detector_int8.onnx` (**43.8 MB**)
  - `detector.onnx` (168 MB, FP32 — pesado para celular fraco)
- **Classes:** `0: bubble`, `1: text_bubble`, `2: text_free` (permite descartar onomatopeias fora de balao).
- **Observacao:** tambem contem `model.safetensors` (172 MB, apenas desktop).

## 3. `monkt/paddleocr-onnx` (OCR latino / portugues)
- **Fonte:** https://huggingface.co/monkt/paddleocr-onnx (e pastas `latin/` e `languages/latin/`)
- **Licenca:** `apache-2.0`
- **Arquivos ONNX para script latino (32 idiomas incluindo Portugues):**
  - `latin/latin_PP-OCRv5_mobile_rec.onnx` (**7.86 MB**, opset 11, shape dinamico `[batch, 3, 32, width]`)
  - `latin/ppocrv5_latin_dict.txt` (**1.63 kB**)
  - `latin/config.json` (1.61 kB)
  - *(Na estrutura `languages/latin/`, o README tambem referencia `rec.onnx` ~7.5 MB e `dict.txt`, alem de `detection/v5/det.onnx` ~84 MB.)*
- **Atencao ao tamanho de `det.onnx`:** como `detection/v5/det.onnx` e grande (~84 MB), validar consumo de RAM ou usar as caixas `text_bubble` do detector + apenas `latin_PP-OCRv5_mobile_rec.onnx`.
