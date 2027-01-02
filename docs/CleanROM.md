# GPD XD Plus com CleanROM

[Issue principal #6](https://github.com/zonaro/Jolven/issues/6) · [Manual](https://zonaro.github.io/Jolven/guia/#cleanrom)

O Jolven confere três propriedades públicas sem root. O fabricante precisa ser GPD, o modelo precisa conter XD Plus e a identificação da build precisa conter CleanROM. A comparação ignora diferenças de maiúsculas. Nos demais dispositivos, os dois itens ficam ocultos e a leitura e escrita das chaves não são iniciadas.

Em **Configurações → Dispositivo (CleanROM)**, consulte os valores de firmware. O app lê cada chave de forma independente, sem listar a tabela inteira. Um campo indisponível pode indicar que a chave não existe ou que o firmware não permite a leitura.

| Tabela | Chaves | Acesso no Jolven |
| --- | --- | --- |
| System | `hdmi_enable_status`, `gearhead:driving_mode_settings_enabled` | Somente valores 0 e 1 são editáveis após concessão de WRITE_SETTINGS. A permissão é conferida e o valor é relido antes e depois de cada alteração. |
| System | `hdmi_cable_plugged`, `hdmi_video_resolution`, `hdmi_video_scale`, `hdmi_color_space`, `hdmi_deep_color` | Leitura. O cabo indica um estado físico e os códigos de vídeo dependem do firmware. Use os ajustes nativos para escolher valores aceitos pelo monitor. |
| Global | `show_netspeed`, `show_percentage` | Leitura |
| Secure | `display_density_forced`, `ui_night_mode`, `double_tap_to_wake`, `wake_gesture_enabled` | Leitura |

O Android pode recusar escritas em chaves de fabricante mesmo com a autorização. Use **Abrir configurações da CleanROM** no menu ou na tela dedicada. O Jolven tenta a ação `com.android.settings.cleanrom.CleanROMSettings` no pacote de configurações, depois a classe `com.android.settings.Settings$CleanROMSettingsActivity`. Em caso de bloqueio, avisa e tenta abrir os ajustes gerais. A autorização pode ser revogada no acesso especial do Android.

## Validação sem root

O teste instrumentado usa o contexto do Jolven para conferir a detecção, as leituras e o atalho nativo. Também confere a recusa de gravação sem permissão. A escrita com `WRITE_SETTINGS` concedida precisa ser testada pela interface do app. O teste de recuperação usa uma pasta temporária e preserva os saves do jogador.

Na [verificação de 02/01/2027](Batch-2027-01-02.md#open-issues), o bloqueio de tela do GPD impediu a conferência visual do item e da tela dedicada ([#7](https://github.com/zonaro/Jolven/issues/7), [#16](https://github.com/zonaro/Jolven/issues/16)) e o teste de escrita autorizada com restauração do valor original ([#12](https://github.com/zonaro/Jolven/issues/12)).

Em uma máquina com os pré-requisitos de compilação instalados e apenas o aparelho de teste conectado e autorizado, após compilar as bibliotecas nativas, execute

```sh
bash gradlew :lemuroid-app:connectedFreeDynamicDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.expectCleanRom=true
```

Para um aparelho sem CleanROM, troque `true` por `false`. Use um dispositivo de teste com backup, pois o Gradle instala as aplicações de teste e pode removê-las ao terminar. O relatório fica no diretório de resultados de testes Android do módulo. Não publique identificadores pessoais do aparelho.

1. No GPD XD Plus com CleanROM 2.1.1.0, verifique os dois itens e compare as 13 leituras com os valores disponíveis no firmware.
2. Recuse a permissão e confira se os interruptores ficam desativados. Autorize pelo Android e retorne ao Jolven.
3. Anote o valor original antes de testar um interruptor. Confira a alteração nos ajustes nativos, restaure o valor e revogue o acesso. Não desligue a saída HDMI se depender dela para operar o dispositivo.
4. Confira se a tela nativa realmente abriu. Uma tela genérica indica que o firmware restringiu o atalho.
5. No aparelho sem CleanROM confirme que os itens não aparecem. Registre versão, modelo, resultado e capturas sem dados pessoais nas verificações #7, #14 e #16.
