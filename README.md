# Reels Blocker
Serviço de acessibilidade Android que bloqueia o separador Reels do Instagram
e deixa abrir os reels recebidos por DM.

## Compilar
- Android Studio: abrir a pasta > Build > Build APK(s)
- ou GitHub: criar repositório, enviar estes ficheiros, separador Actions > Build APK > descarregar o artefacto `reels-blocker-apk`.

## Instalar
Instalar o APK, abrir a app > Abrir definições de acessibilidade > Reels Blocker > Ativar.
(Se aparecer "definição restrita": Info da app > ⋮ > Permitir definições restritas.)

## Se parar de funcionar
O Instagram muda os ids internos (`clips_tab`, `feed_tab`) entre versões. Ajustar em ReelsBlockerService.kt.
