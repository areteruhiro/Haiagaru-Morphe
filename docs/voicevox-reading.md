# VOICEVOXによる読み上げ

設定 → 読み上げ機能 → VOICEVOX・音声モデルの管理を開きます。基本設定の追加ライブラリからも同じ画面を開けます。

1. 利用規約を確認してエンジンをダウンロードします（ARM64で約55.5 MB）。
2. 利用したい話者を含むVVMを個別にダウンロードします（約58～75 MB/モデル）。
3. 音声を選択すると使用する音声合成エンジンがVOICEVOXに切り替わります。
4. 読み上げ速度とピッチを調整し、読み上げを開始します。

Android 8.0以降、64ビットARMまたはx86が必要です。音声合成は端末内で行われます。

## 読み上げ中の操作と設定

- スレのツールバーにある「読み上げ」を再度タップすると一時停止します。表示されたメニューから再開またはクリアができます。
- 「『ここまで読んだ』の次から読み上げる」を有効にすると、既読位置の次から始まります。読み上げが完了したレスは既読位置に反映されます。
- 投稿者名、URL、日付・時刻、連続するｗを個別に省略できます。「読み替え辞書」から文字列と読み方を最大100件登録できます。
- 速度とピッチの設定画面からサンプルを再生できます。
- 「VOICEVOXで先読みするレス数」は0〜10レスから選択できます（初期値3レス）。0でも長文の続きは先行合成します。先読み件数が多いほど処理負荷と一時ファイルの容量が増えます。
- バックグラウンド再生と画面オフ時の読み上げを個別に設定できます。

公式バージョンとライセンス

- [VOICEVOX CORE 0.17.3](https://github.com/VOICEVOX/voicevox_core/releases/tag/0.17.3) (MIT)
- [VOICEVOX ONNX Runtime 1.23.2](https://github.com/VOICEVOX/onnxruntime-builder/releases/tag/voicevox_onnxruntime-1.23.2)
- [VOICEVOX VVM 0.17.1](https://github.com/VOICEVOX/voicevox_vvm/releases/tag/0.17.1) (音声モデルと各話者の利用規約)
- [Open JTalk辞書 1.11](https://github.com/r9y9/open_jtalk/releases/tag/v1.11.1)
- [Gson 2.11.0](https://github.com/google/gson/tree/gson-parent-2.11.0) (Apache-2.0)

パッチに含まれる `chmate/voicevox/api.zip` は、公式Android AARの `classes.jar` とGson 2.11.0をAndroid SDK Build Tools 36.0.0のd8（`--min-api 26 --lib android-35/android.jar`）でDEXに変換したものです。ネイティブライブラリ・辞書・音声モデルは公式リリースから個別取得し、SHA-256を検証して内部ストレージに保存します。`models.json` はVVM 0.17.1の公式READMEのトーク用スタイル表とリリースアセットのサイズ・ハッシュから生成しています。
