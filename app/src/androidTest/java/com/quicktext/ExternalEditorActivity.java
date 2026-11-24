package com.quicktext;
import android.app.Activity;
import android.os.Bundle;
import android.widget.EditText;
import android.text.InputType;
import android.view.inputmethod.InputMethodManager;
/** 独立测试 APK 的输入框，无 Kotlin 运行库依赖。 */
public class ExternalEditorActivity extends Activity {
 @Override protected void onResume() { super.onResume(); }
 @Override protected void onPause() { super.onPause(); }
 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  EditText input=new EditText(this);
  if (getIntent().getBooleanExtra("password", false)) {
   input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
  }
  input.setText("甲乙"); input.setSelection(1);
  setContentView(input); input.requestFocus();
  input.postDelayed(()->((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT),300);
 }
}
