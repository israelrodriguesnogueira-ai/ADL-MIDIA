# Aion Android

Primeira versão nativa para o Galaxy Note 20. Usa Kotlin e Jetpack Compose, com ícone próprio, entrada pelo Google e conversa com o Worker existente. A caixa de mensagem cresce acima do teclado e tem um botão para expandir ou recolher.

## Compilar para teste

Use JDK 17, Gradle 8.9 e Android SDK 35. No mesmo projeto do Google Cloud da credencial web do Aion, registre a credencial OAuth Android para o pacote `br.com.adl.aion.demomonitor` e a impressão digital do certificado usado para assinar o APK. Configure o Client ID OAuth web que o Worker já valida no arquivo pessoal `~/.gradle/gradle.properties`, na propriedade `AION_GOOGLE_CLIENT_ID`. O identificador é público, mas o projeto não contém credenciais nem chaves de assinatura.

A partir de `android-aion`, execute `gradle :app:assembleDebug :app:lintDebug`. O pacote fica em `app/build/outputs/apk/debug/app-debug.apk`. Sem o Client ID, a compilação permite testar a interface inicial, com aviso ao tentar entrar. O login real depende da configuração OAuth e do teste no Galaxy. Uma versão para Google Play exige configuração e assinatura de publicação.

## Distribuir uma atualização do monitor

O monitor usa o pacote `br.com.adl.aion.demomonitor` e aparece como **Aion Monitor Demo**. Preserve esse pacote e a chave de assinatura, e aumente `versionCode` a cada versão distribuída.

No GitHub Actions, configure os segredos `AION_ANDROID_KEYSTORE_BASE64`, `AION_ANDROID_KEYSTORE_PASSWORD` e `AION_ANDROID_KEY_PASSWORD`. Configure as variáveis `AION_ANDROID_KEY_ALIAS` e `AION_ANDROID_CERT_SHA256` com o alias e o SHA-256 do certificado (64 dígitos hexadecimais, sem separadores). Guarde uma cópia protegida da chave fora do repositório. Para gerar o APK assinado, execute **Aion Android** manualmente na branch `aion/android-native` e marque `signed_apk`. A compilação de teste em cada push não disponibiliza um APK para instalação.

Uma instalação antiga assinada com outra chave de teste exige uma migração no Galaxy antes que o Android aceite atualizações no mesmo pacote. A assinatura permite atualizações sobre o app instalado. A distribuição automática e a instalação no aparelho dependem do canal de distribuição configurado.

## Escopo da primeira versão

O app verifica a conta proprietária em `/verificar-acesso` e envia texto para `/api/conversa`. As mensagens e o token ficam em memória durante a sessão. A aba Atividade, os avisos e a execução contínua ainda precisam da fila no servidor. O servidor deve atribuir um identificador persistente a cada tarefa e permitir consultar o estado após reabrir o app. Câmera, microfone e integração com o relógio ficam para os próximos incrementos.
