/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,ts,jsx,tsx}'],
  theme: {
    extend: {
      colors: {
        tomato: {
          50: '#fff1f2',
          100: '#ffe1e3',
          200: '#ffc7cb',
          500: '#e23744',
          600: '#cb202d',
          700: '#a91b26',
        },
        warm: {
          bg: '#faf8f5',
          card: '#ffffff',
          border: '#ece7df',
          muted: '#6b655e',
          ink: '#18181b',
        },
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', '-apple-system', 'sans-serif'],
      },
      boxShadow: {
        soft: '0 2px 12px -2px rgba(24, 24, 27, 0.06), 0 1px 3px rgba(24, 24, 27, 0.04)',
        elevated: '0 12px 32px -8px rgba(24, 24, 27, 0.12)',
      },
    },
  },
  plugins: [],
};
