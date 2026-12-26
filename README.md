# AION Lab 1.2 • Android 10+

Teste local com assinatura temporária, pacote br.app.aion.lab. Instalação separada do AION Auto. Não desative proteções do Android. Não há ordens, saldo simulado nem integração com a confirmação da corretora.

## Rodadas

Abra a sala da IQ, mantenha o mesmo ativo e escala em primeiro plano. O leitor procura uma linha clara ou velas verdes/vermelhas no centro do gráfico. Em janela vertical pressupõe a sala girada no sentido horário. Área permite correção opcional. São três capturas separadas por 24 segundos. Se a imagem estiver ausente ou congelada, tenta novamente. A interrupção do app, troca de orientação ou pausa invalida uma projeção aberta. O estado térmico moderado pausa o app até esfriar e o usuário retomar.

A janela virtual padrão é de 10 minutos a partir da projeção. Para mudar, toque em Pausar, segure Diário, escolha 1, 5 ou 10 minutos e toque em Retomar. Cada prazo tem um modelo independente. Toque em Diário para ver os registros recentes e role o texto dentro da faixa. Voltar retorna ao acompanhamento. O app não mantém a tela ligada.

O aplicativo não conhece o ativo, a escala, o prazo da IQ ou a cotação. Ele confronta o fim do traçado (centro da última vela no modo velas) com uma referência visual anterior. Pressupõe histórico comum suficiente para alinhar escala e deslocamento. Uma projeção pode ser classificada incorretamente. Alterações de escala, troca de ativo, menus, pouco histórico, atraso da página e repetições podem distorcer o resultado. Prefira mostrar um intervalo superior ao prazo da simulação. Sem correspondência, com atraso da captura superior a dois segundos ou movimento abaixo da margem, a rodada é inconclusiva.

## Experimento

O diário salva referência visual, horários, fase, versão, projeções ativa e alternativa e quatro sinais normalizados antes da conferência. A hipótese usa tendência, deslocamento, impulso recente e posição entre extremos, escalados pela variação do traçado. O prazo determina quando medir o resultado e qual conjunto de pesos usar. Escore absoluto abaixo de 0,18 pula a janela. O ajuste da alternativa usa dez desfechos válidos, com atualização dos pesos pelo erro. Nos dez resultados válidos seguintes os dois modelos ficam fixos nas mesmas janelas selecionadas pela regra ativa. A alternativa substitui a regra se acertar pelo menos sete e superar a ativa. Critério experimental sem garantia de desempenho. O placar geral inclui as duas fases. A validação da regra ativa conta apenas os blocos de comparação. Tentativas anteriores às três amostras válidas não são projeções.

Histórico recente limitado a cerca de 12 mil caracteres por prazo. Pesos e totais locais persistem entre sessões. Cada prazo agrupa todos os gráficos analisados. A análise visual não salva nem transmite imagens. A página da IQ usa sua própria conexão. Sem serviço em segundo plano, ADB ou Termux.

## Teste de compilação

Gradle 8.11.1, SDK 35, JDK 17. O fluxo no GitHub testa o leitor e a simulação com dados sintéticos, compila e verifica a assinatura temporária. Testes locais não medem acurácia de mercado ou consumo no aparelho.
