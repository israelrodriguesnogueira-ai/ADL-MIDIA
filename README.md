# AION Auto 1.1 para Android

Esta versão de teste usa o pacote br.app.aion.auto e uma assinatura temporária. Pode coexistir com AION, com sessão independente. Não desative proteções do Android. Ainda requer validação no dispositivo.

Abra AION Auto e entre na sala oficial da IQ se necessário. Em primeiro plano, o app tenta localizar a curva clara ou as velas verdes e vermelhas na região central do gráfico. Em uma janela vertical, pressupõe a sala girada no sentido horário. A opção Área permite ajustar o recorte. Auto área restaura o modo automático. Mantenha o mesmo ativo e escala durante a rodada. A detecção é heurística e pode falhar com menus, outras cores ou outra disposição dos painéis.

São três amostras com intervalo de cinco segundos. Depois do diagnóstico, uma nova rodada começa em 30 segundos. Se o gráfico faltar ou se repetir, a espera aumenta até 12 segundos. Pausar interrompe as capturas. Sair da tela ou girar o aparelho interrompe a rodada. Aquecimento moderado exige retomada manual após esfriar. O consumo térmico no Galaxy ainda precisa ser medido.

A captura local inclui a janela da sala, limitada a 900 por 540 ou o inverso. As imagens ficam só em memória. A página carrega diretamente da IQ. O relatório descreve o movimento passado. O app não prevê vencimentos, não envia ordens e não controla confirmações da corretora.

## Compilação

Android 10 ou posterior. Com Android Studio e SDK 35 instalados no Windows, execute **Gerar-APK.cmd**. Ele usa o Java do Android Studio e Gradle 8.11.1, verificando o SHA-256 da distribuição oficial. Exige internet para baixar as dependências de compilação. O pacote local de teste usa a assinatura de desenvolvimento gerada no computador, com depuração do aplicativo desativada.

Também é possível abrir a pasta no Android Studio e compilar o módulo app com Gradle 8.11.1 e JDK 17 ou 21. A saída fica em app/build/outputs/apk/debug/app-debug.apk. Mantenha a chave de assinatura para atualizações.

O arquivo Check.java contém testes do leitor de gráficos e não faz parte do APK.

## Teste de compilação no GitHub

A ramificação de teste gera um pacote temporário chamado AION-Android na aba Actions. O fluxo executa o teste local com dados sintéticos, verifica a assinatura do APK e imprime o SHA-256. A chave de teste é temporária e não é a chave do monitor anterior. O pacote não instala nem desativa o serviço antigo. Não há acesso a segredos da conta no fluxo de compilação.
