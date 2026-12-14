/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: [
    "./index.html",
    "./src/**/*.{js,ts,jsx,tsx}",
  ],
  theme: {
    extend: {
      colors: {
        indigo: {
          50: '#edf3ff', 100: '#dce7ff', 200: '#bdd2ff', 300: '#96b4ff', 400: '#6a92ff',
          500: '#4b74f6', 600: '#365eea', 700: '#254ed1', 800: '#213da4', 900: '#1d357f',
        },
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', 'sans-serif'],
        mono: ['JetBrains Mono', 'Menlo', 'monospace'],
      },
    },
  },
  plugins: [],
}

